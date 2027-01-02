package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.XmbSilkWaveRibbonColors
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop
import app.linkpoint.viewer.ui.components.applyLiquidGlassOverlayTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
class PspXmbShellAccessibilityRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun wideRailExposesVisibleLocalizedLabelsWithoutDuplicateContentDescriptionAndMeets48dpBounds() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = NavDestination.WORLD
        val unreadCount = 3
        val expectedUnreadSemantics = app.resources.getQuantityString(
            R.plurals.shell_tab_unread_count,
            unreadCount,
            unreadCount,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(960.dp).height(720.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            destinationBadges = mapOf(NavDestination.CHAT to unreadCount),
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selected,
                            onSelectDestination = {},
                            // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                            // accessibility suites exercise the full 12-destination rail, so pin it explicitly.
                            navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val activeInteraction = composeRule.onNodeWithTag("nav_tab_${selected.testTagKey}")
        val _ = activeInteraction.assertWidthIsAtLeast(48.dp)
        val _ = activeInteraction.assertHeightIsAtLeast(48.dp)
        val activeNode = activeInteraction.fetchSemanticsNode()
        val activeLabel = app.getString(selected.railLabelRes)
        assertEquals(Role.Tab, activeNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(true, activeNode.config.getOrNull(SemanticsProperties.Selected))
        assertEquals(listOf(activeLabel), activeNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
        assertNull(
            "Active wide-rail tab must not set duplicate contentDescription",
            activeNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        val inactiveDestinations = NavDestination.ALL_ITEMS.filterNot { it == selected }
        assertEquals(11, inactiveDestinations.size)

        for (dest in inactiveDestinations) {
            val interaction = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = interaction.assertWidthIsAtLeast(48.dp)
            val _ = interaction.assertHeightIsAtLeast(48.dp)
            val node = interaction.fetchSemanticsNode()
            val expectedLabel = app.getString(dest.railLabelRes)
            assertEquals(Role.Tab, node.config.getOrNull(SemanticsProperties.Role))
            assertEquals(false, node.config.getOrNull(SemanticsProperties.Selected))
            assertEquals(
                "Inactive PSP XMB wide-rail tab ${dest.name} must expose localized rail label via Text",
                listOf(expectedLabel),
                node.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )

            val contentDescriptions = node.config.getOrNull(SemanticsProperties.ContentDescription)
            val stateDescription = node.config.getOrNull(SemanticsProperties.StateDescription)
            val fullLabel = app.getString(dest.labelRes)
            if (dest == NavDestination.CHAT) {
                assertNull(
                    "Inactive non-abbreviated tab with unread badge must not set ContentDescription",
                    contentDescriptions,
                )
                assertEquals(
                    "Inactive tab with unread badge must expose unread count via StateDescription",
                    expectedUnreadSemantics,
                    stateDescription,
                )
            } else if (
                dest in setOf(
                    NavDestination.INVENTORY,
                    NavDestination.MUTE_LIST,
                    NavDestination.TRANSACTIONS,
                ) && !expectedLabel.equals(fullLabel, ignoreCase = true)
            ) {
                // Abbreviated rail labels preserve the full destination name for TalkBack.
                assertEquals(
                    "Inactive tab ${dest.name} with abbreviated rail label must expose full label",
                    listOf(fullLabel),
                    contentDescriptions,
                )
                assertNull(stateDescription)
            } else {
                assertNull(
                    "Inactive tab ${dest.name} must not set duplicate contentDescription when Text label is visible",
                    contentDescriptions,
                )
                assertNull(stateDescription)
            }
        }
    }

    @Test
    fun selectingInactiveWideRailTabUpdatesSelectionWhileKeepingVisibleLabelsWithoutDuplicateContentDescription() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            var selected by remember { mutableStateOf(NavDestination.WORLD) }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(960.dp).height(720.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selected,
                            onSelectDestination = { selected = it },
                            // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                            // accessibility suites exercise the full 12-destination rail, so pin it explicitly.
                            navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").performClick()
        composeRule.waitForIdle()

        val mapNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").fetchSemanticsNode()
        assertEquals(true, mapNode.config.getOrNull(SemanticsProperties.Selected))
        assertEquals(
            listOf(app.getString(NavDestination.MAP.railLabelRes)),
            mapNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        assertNull(mapNode.config.getOrNull(SemanticsProperties.ContentDescription))

        val worldNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").fetchSemanticsNode()
        assertEquals(false, worldNode.config.getOrNull(SemanticsProperties.Selected))
        assertEquals(
            listOf(app.getString(NavDestination.WORLD.railLabelRes)),
            worldNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        assertNull(worldNode.config.getOrNull(SemanticsProperties.ContentDescription))
    }

    @Test
    fun compactCrossbarTabsMeet48dpMinimumTouchTargetBounds() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(720.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        for (dest in NavDestination.COMPACT_ITEMS) {
            val interaction = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = interaction.assertWidthIsAtLeast(48.dp)
            val _ = interaction.assertHeightIsAtLeast(48.dp)
            val node = interaction.fetchSemanticsNode()
            assertEquals(Role.Tab, node.config.getOrNull(SemanticsProperties.Role))
            assertEquals(
                listOf(app.getString(dest.labelRes)),
                node.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
        }
    }

    @Test
    fun dockedWideRailDestinationAvoidsDuplicateContentDescriptionWhilePreservingUnreadBadge() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val unreadCount = 2
        val expectedUnreadSemantics = app.resources.getQuantityString(
            R.plurals.shell_tab_unread_count,
            unreadCount,
            unreadCount,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(960.dp).height(720.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            destinationBadges = mapOf(NavDestination.CHAT to unreadCount),
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            dockedDestination = NavDestination.CHAT,
                            onSelectDestination = {},
                            // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                            // accessibility suites exercise the full 12-destination rail, so pin it explicitly.
                            navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val dockedChatNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").fetchSemanticsNode()
        val chatLabel = app.getString(NavDestination.CHAT.railLabelRes)
        assertEquals(listOf(chatLabel), dockedChatNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
        assertNull(dockedChatNode.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals(expectedUnreadSemantics, dockedChatNode.config.getOrNull(SemanticsProperties.StateDescription))
    }

    @Test
    fun compactModeRendersTopPivotStripAndFiveDotAxisSynchronizedWithBottomCrossbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(Modifier.width(411.dp).height(891.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selected,
                            onSelectDestination = { selected = it },
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_psp_xmb_pivot_strip").assertExists()
        val _ = composeRule.onNodeWithTag("shell_psp_xmb_dot_axis").assertExists()
        val _ = composeRule.onNodeWithTag("shell_psp_xmb_crossbar").assertExists()
        composeRule.onNodeWithTag("shell_psp_xmb_rail").assertDoesNotExist()

        for (dest in NavigationLayoutProjection.DEFAULT.pivotItems) {
            val pivotTab = composeRule.onNodeWithTag("xmb_pivot_tab_${dest.testTagKey}")
            val _ = pivotTab.assertExists()
            val _ = pivotTab.assertWidthIsAtLeast(48.dp)
            val _ = pivotTab.assertHeightIsAtLeast(48.dp)
            val node = pivotTab.fetchSemanticsNode()
            assertEquals(Role.Tab, node.config.getOrNull(SemanticsProperties.Role))
            assertEquals(dest == NavDestination.WORLD, node.config.getOrNull(SemanticsProperties.Selected))
            val _ = composeRule.onNodeWithTag("xmb_pivot_dot_${dest.testTagKey}").assertExists()
        }

        // Active dot is larger than inactive dots
        val activeDotWidth = composeRule.onNodeWithTag("xmb_pivot_dot_${NavDestination.WORLD.testTagKey}").getUnclippedBoundsInRoot().width
        val inactiveDotWidth = composeRule.onNodeWithTag("xmb_pivot_dot_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot().width
        assertTrue("Active dot ($activeDotWidth) should be wider than inactive dot ($inactiveDotWidth)", activeDotWidth > inactiveDotWidth)

        // Tapping a pivot tab updates selected destination, pivot selection, dot axis, and bottom crossbar
        val _ = composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.INVENTORY.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.INVENTORY, selected)
        assertEquals(
            true,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.INVENTORY.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        assertEquals(
            true,
            composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        val newActiveDotWidth = composeRule.onNodeWithTag("xmb_pivot_dot_${NavDestination.INVENTORY.testTagKey}").getUnclippedBoundsInRoot().width
        val oldActiveDotWidth = composeRule.onNodeWithTag("xmb_pivot_dot_${NavDestination.WORLD.testTagKey}").getUnclippedBoundsInRoot().width
        assertTrue("Newly active dot ($newActiveDotWidth) should be wider than deactivated dot ($oldActiveDotWidth)", newActiveDotWidth > oldActiveDotWidth)

        // Tapping a bottom crossbar tab updates top pivot strip and dot axis
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, selected)
        assertEquals(
            true,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.CHAT.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        assertEquals(
            false,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.INVENTORY.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )

        // Tapping RADAR in top pivot strip selects RADAR and projects to FRIENDS on bottom crossbar
        val _ = composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.RADAR.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.RADAR, selected)
        assertEquals(
            true,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.RADAR.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        assertEquals(
            true,
            composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
    }

    @Test
    fun wideModeHidesCompactPivotStripAndShowsWideRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(Modifier.width(960.dp).height(720.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                            // accessibility suites exercise the full 12-destination rail, so pin it explicitly.
                            navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_psp_xmb_rail").assertExists()
        composeRule.onNodeWithTag("shell_psp_xmb_pivot_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_psp_xmb_dot_axis").assertDoesNotExist()
    }

    @Test
    fun compactHeightLandscapeMergesHeaderIntoRailWithBudgetedMetricsAnd48dpTouchTargets() {
        RuntimeEnvironment.setQualifiers("w840dp-h412dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(Modifier.width(840.dp).height(412.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = true,
                            isCompactHeight = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                            // accessibility suites exercise the full 12-destination rail, so pin it explicitly.
                            navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val railNode = composeRule.onNodeWithTag("shell_psp_xmb_rail")
        val _ = railNode.assertIsDisplayed()
        val railBounds = railNode.getUnclippedBoundsInRoot()

        val railFitMetrics = composeRule
            .onNode(
                SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey) and
                    hasAnyAncestor(hasTestTag("shell_psp_xmb_rail")),
            )
            .fetchSemanticsNode()
            .config[ShellRailFitMetricsKey]
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, railFitMetrics.headerHeight)
        assertTrue(
            "Compact-height 412dp PSP XMB rail with merged header must require scroll",
            railFitMetrics.requiresScroll,
        )

        val headerNode = composeRule.onNode(
            hasTestTag("shell_compact_rail_header") and hasAnyAncestor(hasTestTag("shell_psp_xmb_rail")),
        )
        val _ = headerNode.assertIsDisplayed()
        val _ = headerNode.assertWidthIsAtLeast(48.dp)
        val _ = headerNode.assertHeightIsAtLeast(48.dp)
        val headerBounds = headerNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Merged rail header (${headerBounds.left}..${headerBounds.right}) must lie within rail (${railBounds.left}..${railBounds.right})",
            headerBounds.left >= railBounds.left - 0.5.dp && headerBounds.right <= railBounds.right + 0.5.dp,
        )

        val actionsButtonNode = composeRule.onNode(
            hasTestTag("shell_rail_header_actions_button") and hasAnyAncestor(hasTestTag("shell_psp_xmb_rail")),
        )
        val _ = actionsButtonNode.assertIsDisplayed()
        val _ = actionsButtonNode.assertWidthIsAtLeast(48.dp)
        val _ = actionsButtonNode.assertHeightIsAtLeast(48.dp)
        val actionsBounds = actionsButtonNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Merged rail header actions button (${actionsBounds.left}..${actionsBounds.right}) must lie within rail (${railBounds.left}..${railBounds.right})",
            actionsBounds.left >= railBounds.left - 0.5.dp && actionsBounds.right <= railBounds.right + 0.5.dp,
        )

        for (dest in NavDestination.ALL_ITEMS) {
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = tabNode.assertExists()
            val _ = tabNode.performScrollTo()
            composeRule.waitForIdle()
            val _ = tabNode.assertWidthIsAtLeast(48.dp)
            val _ = tabNode.assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun frostedWideRailAndTopBarRenderAcrossGlassEnabledAndOpaqueFallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val lightPalette = Palettes.ALL.first { it.light }

        composeRule.setContent {
            var glassEnabled by remember { mutableStateOf(true) }
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(palette = lightPalette, layout = LayoutPacks.PSP_XMB) {
                    Box(Modifier.width(960.dp).height(720.dp)) {
                        PspXmbShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Ahern",
                                balance = "L$ 0",
                                isWide = true,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.WORLD,
                                onSelectDestination = { glassEnabled = false },
                                // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                                // accessibility suites exercise the full 12-destination rail, so pin it explicitly.
                                navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                            ),
                        ) {
                            Text("Content")
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_psp_xmb_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_psp_xmb_rail").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Ahern").assertIsDisplayed()

        // Switch to opaque fallback (LocalGlassEffectsEnabled = false) and verify chrome remains mounted.
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_psp_xmb_rail").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Ahern").assertIsDisplayed()
    }

    @Test
    fun compactCrossbarRendersWithPspXmbLayoutPack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val lightPalette = Palettes.ALL.first { it.light }

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette, layout = LayoutPacks.PSP_XMB) {
                Box(Modifier.width(411.dp).height(891.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern",
                            balance = "L$ 0",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_psp_xmb_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_psp_xmb_crossbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Ahern").assertIsDisplayed()
    }

    @Test
    fun compactPivotStripRendersUnreadBadgesWithUniqueTagsAndTalkBackSemanticsWithoutDuplicateLabels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var badges by mutableStateOf(
            mapOf(
                NavDestination.CHAT to 5,
                NavDestination.FRIENDS to 120,
                NavDestination.RADAR to 2,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(Modifier.width(411.dp).height(891.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            destinationBadges = badges,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        // Pivot badges use unique xmb_pivot_badge_* tags that do not collide with crossbar nav_tab_badge_* tags.
        val _ = composeRule.onNodeWithTag("xmb_pivot_badge_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("xmb_pivot_badge_${NavDestination.FRIENDS.testTagKey}", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("xmb_pivot_badge_${NavDestination.RADAR.testTagKey}", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("xmb_pivot_badge_${NavDestination.WORLD.testTagKey}", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("xmb_pivot_badge_${NavDestination.INVENTORY.testTagKey}", useUnmergedTree = true).assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("nav_tab_badge_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("nav_tab_badge_${NavDestination.FRIENDS.testTagKey}", useUnmergedTree = true).assertIsDisplayed()

        for (dest in NavigationLayoutProjection.DEFAULT.pivotItems) {
            val node = composeRule.onNodeWithTag("xmb_pivot_tab_${dest.testTagKey}").fetchSemanticsNode()
            val expectedLabel = app.getString(dest.labelRes)
            assertEquals(Role.Tab, node.config.getOrNull(SemanticsProperties.Role))
            assertEquals(
                "Pivot tab ${dest.name} must expose only its localized label in SemanticsProperties.Text",
                listOf(expectedLabel),
                node.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            val count = badges[dest] ?: 0
            val contentDescriptions = node.config.getOrNull(SemanticsProperties.ContentDescription)
            val stateDescription = node.config.getOrNull(SemanticsProperties.StateDescription)
            assertNull(
                "Pivot tab ${dest.name} must not set ContentDescription when full label Text is visible",
                contentDescriptions,
            )
            if (count > 0) {
                val expectedUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, count, count)
                assertEquals(
                    "Badged pivot tab ${dest.name} must expose localized unread plural via StateDescription",
                    expectedUnread,
                    stateDescription,
                )
            } else {
                assertNull(
                    "Unbadged pivot tab ${dest.name} must not set StateDescription",
                    stateDescription,
                )
            }
        }

        // Clearing badge counts hides all pivot badges and clears unread StateDescription.
        badges = emptyMap()
        composeRule.waitForIdle()

        for (dest in NavigationLayoutProjection.DEFAULT.pivotItems) {
            composeRule.onNodeWithTag("xmb_pivot_badge_${dest.testTagKey}", useUnmergedTree = true).assertDoesNotExist()
            val node = composeRule.onNodeWithTag("xmb_pivot_tab_${dest.testTagKey}").fetchSemanticsNode()
            assertNull(node.config.getOrNull(SemanticsProperties.ContentDescription))
            assertNull(node.config.getOrNull(SemanticsProperties.StateDescription))
        }
    }

    @Test
    fun compactPivotStripShowsInlineActiveBarCueSynchronizedWithTabSwitchesAndDotAxis() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(Modifier.width(411.dp).height(891.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selected,
                            onSelectDestination = { selected = it },
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        fun assertActiveBarOnlyFor(expectedActive: NavDestination) {
            for (dest in NavigationLayoutProjection.DEFAULT.pivotItems) {
                val barTag = "xmb_pivot_active_bar_${dest.testTagKey}"
                if (dest == expectedActive) {
                    val barNode = composeRule.onNodeWithTag(barTag, useUnmergedTree = true)
                    val _ = barNode.assertIsDisplayed()
                    val bounds = barNode.getUnclippedBoundsInRoot()
                    assertTrue("Active bar width (${bounds.width}) must be > 0.dp", bounds.width > 0.dp)
                    assertTrue("Active bar height (${bounds.height}) must be >= 1.5.dp", bounds.height >= 1.5.dp)
                } else {
                    composeRule.onNodeWithTag(barTag, useUnmergedTree = true).assertDoesNotExist()
                }
            }
        }

        assertActiveBarOnlyFor(NavDestination.WORLD)

        val _ = composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.CHAT.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, selected)
        assertActiveBarOnlyFor(NavDestination.CHAT)
        val chatDotWidth = composeRule.onNodeWithTag("xmb_pivot_dot_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot().width
        val worldDotWidth = composeRule.onNodeWithTag("xmb_pivot_dot_${NavDestination.WORLD.testTagKey}").getUnclippedBoundsInRoot().width
        assertTrue("Active CHAT dot ($chatDotWidth) should be wider than WORLD dot ($worldDotWidth)", chatDotWidth > worldDotWidth)

        // Switching to RADAR moves the active bar and dot to RADAR while projecting crossbar selection to FRIENDS.
        val _ = composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.RADAR.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.RADAR, selected)
        assertActiveBarOnlyFor(NavDestination.RADAR)
        val radarDotWidth = composeRule.onNodeWithTag("xmb_pivot_dot_${NavDestination.RADAR.testTagKey}").getUnclippedBoundsInRoot().width
        val inactiveChatDotWidth = composeRule.onNodeWithTag("xmb_pivot_dot_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot().width
        assertTrue("Active RADAR dot ($radarDotWidth) should be wider than inactive CHAT dot ($inactiveChatDotWidth)", radarDotWidth > inactiveChatDotWidth)
        assertEquals(
            true,
            composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
    }

    @Test
    fun compactPivotStripWithBadgesMeets48dpTouchTargetsAt360dpAnd411dpWidths() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var viewportWidth by mutableStateOf(360.dp)
        val badges = mapOf(
            NavDestination.CHAT to 7,
            NavDestination.FRIENDS to 120,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(Modifier.width(viewportWidth).height(800.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            destinationBadges = badges,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        for (width in listOf(360.dp, 411.dp)) {
            viewportWidth = width
            composeRule.waitForIdle()

            for (dest in NavigationLayoutProjection.DEFAULT.pivotItems) {
                val pivotTab = composeRule.onNodeWithTag("xmb_pivot_tab_${dest.testTagKey}")
                val _ = pivotTab.assertExists()
                val _ = pivotTab.assertWidthIsAtLeast(48.dp)
                val _ = pivotTab.assertHeightIsAtLeast(48.dp)
            }
            val _ = composeRule.onNodeWithTag("xmb_pivot_badge_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("xmb_pivot_badge_${NavDestination.FRIENDS.testTagKey}", useUnmergedTree = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("xmb_pivot_active_bar_${NavDestination.WORLD.testTagKey}", useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun allCanonicalPalettesPassWcagContrastOverFrostedWaveScrim() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val glassAlpha = 0.82f

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette = palette, layout = LayoutPacks.PSP_XMB)
            val backdropBases = listOf(
                cs.background,
                cs.surfaceContainerLow.copy(alpha = 0.82f).compositeOver(cs.background),
            )
            val ribbons = listOf(
                cs.primary to 0.16f,
                cs.secondary to 0.13f,
                cs.tertiary to 0.10f,
            )

            for (base in backdropBases) {
                for ((ribbonColor, ribbonAlpha) in ribbons) {
                    val crestAlpha = (ribbonAlpha * 2.4f).coerceAtMost(0.45f)
                    val waveRibbon = ribbonColor.copy(alpha = ribbonAlpha).compositeOver(base)
                    val waveCrest = ribbonColor.copy(alpha = crestAlpha).compositeOver(waveRibbon)
                    val frostedSurface = cs.surfaceContainerLow.copy(alpha = glassAlpha).compositeOver(waveCrest)

                    val onSurfaceRatio = ColorContrast.contrastRatio(cs.onSurface, frostedSurface)
                    assertTrue(
                        "Palette ${palette.key}: onSurface contrast $onSurfaceRatio must be >= ${ColorContrast.WCAG_AA_TEXT}",
                        onSurfaceRatio >= ColorContrast.WCAG_AA_TEXT,
                    )

                    val onSurfaceVariantRatio = ColorContrast.contrastRatio(cs.onSurfaceVariant, frostedSurface)
                    assertTrue(
                        "Palette ${palette.key}: onSurfaceVariant contrast $onSurfaceVariantRatio must be >= ${ColorContrast.WCAG_AA_TEXT}",
                        onSurfaceVariantRatio >= ColorContrast.WCAG_AA_TEXT,
                    )

                    val primaryRatio = ColorContrast.contrastRatio(cs.primary, frostedSurface)
                    assertTrue(
                        "Palette ${palette.key}: primary contrast $primaryRatio must be >= ${ColorContrast.WCAG_AA_CHROME}",
                        primaryRatio >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }

    @Test
    fun allCanonicalPalettesPassWcagContrastForResolvedPspXmbChromeColorsOverFrostedEnvelope() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val glassAlpha = 0.82f
        val refractionStrength = 0.95f
        val activeHaloAlpha = 0.24f
        val epsilon = 0.01

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette = palette, layout = LayoutPacks.PSP_XMB)
            val extra = buildLinkpointExtraColors(palette = palette, layout = LayoutPacks.PSP_XMB)
            val look = LookResolver.resolve(
                layout = LayoutPacks.PSP_XMB,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
            )
            val chromeColors = resolvePspXmbChromeColors(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
            )
            val overlaidTint = if (look.paletteOverlayEnabled) {
                applyLiquidGlassOverlayTint(
                    tint = cs.surfaceContainerHigh,
                    overlayColor = look.paletteOverlayColor,
                    overlayOpacity = look.paletteOverlayOpacity,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                )
            } else {
                cs.surfaceContainerHigh
            }
            val resolvedTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = overlaidTint,
                alpha = glassAlpha,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = refractionStrength,
            )
            val envelope = ColorContrast.liquidGlassCompositeEnvelope(
                tint = resolvedTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = refractionStrength,
            )
            val activeHaloOverlay = cs.primary.copy(alpha = activeHaloAlpha)

            envelope.forEachIndexed { idx, frostedBg ->
                val primaryRatio = ColorContrast.contrastRatio(chromeColors.primaryForeground, frostedBg)
                assertTrue(
                    "Palette ${palette.key} envelope[$idx]: primaryForeground contrast $primaryRatio < ${ColorContrast.WCAG_AA_TEXT}",
                    primaryRatio >= ColorContrast.WCAG_AA_TEXT - epsilon,
                )

                val secondaryRatio = ColorContrast.contrastRatio(chromeColors.secondaryForeground, frostedBg)
                assertTrue(
                    "Palette ${palette.key} envelope[$idx]: secondaryForeground contrast $secondaryRatio < ${ColorContrast.WCAG_AA_TEXT}",
                    secondaryRatio >= ColorContrast.WCAG_AA_TEXT - epsilon,
                )

                val accentRatio = ColorContrast.contrastRatio(chromeColors.accentForeground, frostedBg)
                assertTrue(
                    "Palette ${palette.key} envelope[$idx]: accentForeground contrast $accentRatio < ${ColorContrast.WCAG_AA_TEXT}",
                    accentRatio >= ColorContrast.WCAG_AA_TEXT - epsilon,
                )

                val haloBg = ColorContrast.compositeOver(activeHaloOverlay, frostedBg)
                val haloRatio = ColorContrast.contrastRatio(chromeColors.accentForeground, haloBg)
                assertTrue(
                    "Palette ${palette.key} envelope[$idx]: active icon over 0.24f halo contrast $haloRatio < ${ColorContrast.WCAG_AA_CHROME}",
                    haloRatio >= ColorContrast.WCAG_AA_CHROME - epsilon,
                )
            }
        }
    }

    private fun xmbSilkWaveCumulativeSurfaces(
        backdropBases: List<Color>,
        ribbons: List<XmbSilkWaveRibbonColors>,
    ): List<Color> {
        var surfaces = backdropBases
        for (ribbon in ribbons) {
            surfaces = surfaces.flatMap { surface ->
                val fillOnly = ribbon.fillColor.compositeOver(surface)
                val crestOnly = ribbon.crestColor.compositeOver(surface)
                val crestOverFill = ribbon.crestColor.compositeOver(fillOnly)
                listOf(surface, fillOnly, crestOnly, crestOverFill)
            }
        }
        return surfaces
    }

    @Test
    fun allCanonicalPalettesPassDirectWcagContrastOverClampedXmbSilkWaveCrests() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        var palettesWithVisibleCrests = 0

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette = palette, layout = LayoutPacks.PSP_XMB)
            val backdropBases = listOf(
                cs.background,
                cs.surfaceContainerLow,
                cs.surfaceContainerLow.copy(alpha = ColorContrast.XMB_WAVE_BACKDROP_MID_ALPHA).compositeOver(cs.background),
            )
            val ribbons = ColorContrast.resolveXmbSilkWaveRibbons(cs)
            assertEquals("Expected 3 silk wave ribbons", 3, ribbons.size)

            if (ribbons.any { it.crestColor.alpha > it.fillColor.alpha && it.fillColor.alpha > 0f }) {
                palettesWithVisibleCrests++
            }

            val cumulativeSurfaces = xmbSilkWaveCumulativeSurfaces(backdropBases, ribbons)
            assertEquals("Expected 192 cumulative silk wave composite states", 192, cumulativeSurfaces.size)

            for (surface in cumulativeSurfaces) {
                val onSurfaceRatio = ColorContrast.contrastRatio(cs.onSurface, surface)
                assertTrue(
                    "Palette ${palette.key}: cumulative onSurface contrast $onSurfaceRatio must be >= ${ColorContrast.WCAG_AA_TEXT}",
                    onSurfaceRatio >= ColorContrast.WCAG_AA_TEXT,
                )

                val onSurfaceVariantRatio = ColorContrast.contrastRatio(cs.onSurfaceVariant, surface)
                assertTrue(
                    "Palette ${palette.key}: cumulative onSurfaceVariant contrast $onSurfaceVariantRatio must be >= ${ColorContrast.WCAG_AA_TEXT}",
                    onSurfaceVariantRatio >= ColorContrast.WCAG_AA_TEXT,
                )

                val primaryRatio = ColorContrast.contrastRatio(cs.primary, surface)
                assertTrue(
                    "Palette ${palette.key}: cumulative primary contrast $primaryRatio must be >= ${ColorContrast.WCAG_AA_CHROME}",
                    primaryRatio >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }

        assertTrue(
            "Palettes with contrast headroom must preserve visible silk wave bands and top crest highlights",
            palettesWithVisibleCrests > 0,
        )
    }

    @Test
    fun allCanonicalPalettesPassHighContrastFloorsOverClampedXmbSilkWaveRibbons() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(
                palette = palette,
                layout = LayoutPacks.PSP_XMB,
                highContrast = true,
            )
            val backdropBases = listOf(
                cs.background,
                cs.surfaceContainerLow,
                cs.surfaceContainerLow.copy(alpha = ColorContrast.XMB_WAVE_BACKDROP_MID_ALPHA).compositeOver(cs.background),
            )
            val ribbons = ColorContrast.resolveXmbSilkWaveRibbons(cs, highContrast = true)
            assertEquals("Expected 3 silk wave ribbons", 3, ribbons.size)

            val cumulativeSurfaces = xmbSilkWaveCumulativeSurfaces(backdropBases, ribbons)
            assertEquals("Expected 192 cumulative silk wave composite states", 192, cumulativeSurfaces.size)

            for (surface in cumulativeSurfaces) {
                val onSurfaceRatio = ColorContrast.contrastRatio(cs.onSurface, surface)
                assertTrue(
                    "Palette ${palette.key} (HC): cumulative onSurface contrast $onSurfaceRatio must be >= ${ColorContrast.WCAG_HIGH_CONTRAST_TEXT}",
                    onSurfaceRatio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )

                val onSurfaceVariantRatio = ColorContrast.contrastRatio(cs.onSurfaceVariant, surface)
                assertTrue(
                    "Palette ${palette.key} (HC): cumulative onSurfaceVariant contrast $onSurfaceVariantRatio must be >= ${ColorContrast.WCAG_HIGH_CONTRAST_TEXT}",
                    onSurfaceVariantRatio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )

                val primaryRatio = ColorContrast.contrastRatio(cs.primary, surface)
                assertTrue(
                    "Palette ${palette.key} (HC): cumulative primary contrast $primaryRatio must be >= ${ColorContrast.WCAG_HIGH_CONTRAST_CHROME}",
                    primaryRatio >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
            }
        }
    }

    @Test
    fun resolveXmbSilkWaveRibbonsClampsCumulativeOverlapWhenSingleRibbonsPassAlone() {
        val baseScheme = buildLinkpointColorScheme(
            palette = Palettes.ALL.first(),
            layout = LayoutPacks.PSP_XMB,
        )
        val ribbonTint = Color(0xFFB8B8B8)
        val tightScheme = baseScheme.copy(
            background = Color.Black,
            surfaceContainerLow = Color.Black,
            onSurface = Color.White,
            onSurfaceVariant = Color.White,
            primary = ribbonTint,
            secondary = ribbonTint,
            tertiary = ribbonTint,
        )
        val backdropBases = listOf(
            tightScheme.background,
            tightScheme.surfaceContainerLow,
            tightScheme.surfaceContainerLow.copy(alpha = ColorContrast.XMB_WAVE_BACKDROP_MID_ALPHA)
                .compositeOver(tightScheme.background),
        )
        val requestedFillAlphas = listOf(
            ColorContrast.XMB_WAVE_PRIMARY_FILL_ALPHA,
            ColorContrast.XMB_WAVE_SECONDARY_FILL_ALPHA,
            ColorContrast.XMB_WAVE_TERTIARY_FILL_ALPHA,
        )
        val unclampedRibbons = requestedFillAlphas.map { fillAlpha ->
            val crestAlpha = (fillAlpha * ColorContrast.XMB_WAVE_CREST_ALPHA_MULTIPLIER)
                .coerceAtMost(ColorContrast.XMB_WAVE_CREST_ALPHA_MAX)
            XmbSilkWaveRibbonColors(
                fillColor = ribbonTint.copy(alpha = fillAlpha),
                crestColor = ribbonTint.copy(alpha = crestAlpha),
            )
        }

        // Precondition: each ribbon passes WCAG AA on its own at full alpha (so naive per-ribbon clamping would not clamp).
        for (ribbon in unclampedRibbons) {
            for (base in backdropBases) {
                val fillOnly = ribbon.fillColor.compositeOver(base)
                val crestOnly = ribbon.crestColor.compositeOver(base)
                val crestOverFill = ribbon.crestColor.compositeOver(fillOnly)
                for (surface in listOf(fillOnly, crestOnly, crestOverFill)) {
                    assertTrue(
                        "Expected single unclamped ribbon to pass onSurface floor",
                        ColorContrast.contrastRatio(tightScheme.onSurface, surface) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "Expected single unclamped ribbon to pass onSurfaceVariant floor",
                        ColorContrast.contrastRatio(tightScheme.onSurfaceVariant, surface) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "Expected single unclamped ribbon to pass primary floor",
                        ColorContrast.contrastRatio(tightScheme.primary, surface) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }

        // Precondition: stacking all three unclamped ribbons in draw order fails WCAG AA.
        val unclampedCumulative = xmbSilkWaveCumulativeSurfaces(backdropBases, unclampedRibbons)
        assertTrue(
            "Expected overlapping unclamped ribbons to violate WCAG AA floors",
            unclampedCumulative.any { surface ->
                ColorContrast.contrastRatio(tightScheme.onSurface, surface) < ColorContrast.WCAG_AA_TEXT ||
                    ColorContrast.contrastRatio(tightScheme.onSurfaceVariant, surface) < ColorContrast.WCAG_AA_TEXT ||
                    ColorContrast.contrastRatio(tightScheme.primary, surface) < ColorContrast.WCAG_AA_CHROME
            },
        )

        val resolved = ColorContrast.resolveXmbSilkWaveRibbons(tightScheme)
        assertEquals("Expected 3 silk wave ribbons", 3, resolved.size)
        resolved.forEachIndexed { idx, ribbon ->
            assertTrue(
                "Expected ribbon[$idx] to retain positive alpha when base scheme has headroom",
                ribbon.fillColor.alpha > 0f,
            )
            assertTrue(
                "Expected ribbon[$idx] fill alpha ${ribbon.fillColor.alpha} to be clamped below ${requestedFillAlphas[idx]}",
                ribbon.fillColor.alpha < requestedFillAlphas[idx],
            )
        }

        val resolvedCumulative = xmbSilkWaveCumulativeSurfaces(backdropBases, resolved)
        for (surface in resolvedCumulative) {
            val onSurfaceRatio = ColorContrast.contrastRatio(tightScheme.onSurface, surface)
            assertTrue(
                "Tight scheme: cumulative onSurface contrast $onSurfaceRatio must be >= ${ColorContrast.WCAG_AA_TEXT}",
                onSurfaceRatio >= ColorContrast.WCAG_AA_TEXT,
            )
            val onSurfaceVariantRatio = ColorContrast.contrastRatio(tightScheme.onSurfaceVariant, surface)
            assertTrue(
                "Tight scheme: cumulative onSurfaceVariant contrast $onSurfaceVariantRatio must be >= ${ColorContrast.WCAG_AA_TEXT}",
                onSurfaceVariantRatio >= ColorContrast.WCAG_AA_TEXT,
            )
            val primaryRatio = ColorContrast.contrastRatio(tightScheme.primary, surface)
            assertTrue(
                "Tight scheme: cumulative primary contrast $primaryRatio must be >= ${ColorContrast.WCAG_AA_CHROME}",
                primaryRatio >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun resolveXmbSilkWaveRibbonsReturnsZeroAlphaWhenCustomSchemeFailsBaseFloor() {
        val baseScheme = buildLinkpointColorScheme(
            palette = Palettes.ALL.first(),
            layout = LayoutPacks.PSP_XMB,
            highContrast = true,
        )
        val failingScheme = baseScheme.copy(
            onSurface = baseScheme.background,
            onSurfaceVariant = baseScheme.background,
            primary = baseScheme.background,
        )

        val ribbons = ColorContrast.resolveXmbSilkWaveRibbons(failingScheme, highContrast = true)
        assertEquals("Expected 3 silk wave ribbons", 3, ribbons.size)
        for (ribbon in ribbons) {
            assertEquals("Expected zero-alpha fill when base scheme fails floor", 0f, ribbon.fillColor.alpha, 0f)
            assertEquals("Expected zero-alpha crest when base scheme fails floor", 0f, ribbon.crestColor.alpha, 0f)
        }
    }

    @Test
    fun allCanonicalPalettesMeetNonTextContrastForPspXmbFrostedCardBorders() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette = palette, layout = LayoutPacks.PSP_XMB)
            val extra = buildLinkpointExtraColors(palette = palette, layout = LayoutPacks.PSP_XMB, scheme = cs)
            val look = LookResolver.resolve(LayoutPacks.PSP_XMB, cs, extra)

            val border = previewCardBorder(
                previewLook = look,
                colorScheme = cs,
                activeLayout = LayoutPacks.PSP_XMB,
            )
            assertNotNull("Palette ${palette.key}: PSP_XMB_FROSTED preview card must define a border", border)
            val borderColor = (border!!.brush as SolidColor).value

            assertEquals(
                "Palette ${palette.key}: previewCardBorder must match ColorContrast.resolveXmbFrostedCardBorder",
                ColorContrast.resolveXmbFrostedCardBorder(cs),
                borderColor,
            )

            for (bg in listOf(cs.background, cs.surfaceContainerLow)) {
                val compositedBorder = borderColor.compositeOver(bg)
                val borderRatio = ColorContrast.contrastRatio(compositedBorder, bg)
                assertTrue(
                    "Palette ${palette.key}: PSP_XMB_FROSTED border contrast $borderRatio must be >= ${ColorContrast.WCAG_AA_CHROME}",
                    borderRatio >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    private fun renderNodeToBitmap(
        rootView: View,
        tag: String,
    ): Bitmap = renderMatcherToBitmap(rootView, hasTestTag(tag))

    private fun renderMatcherToBitmap(
        rootView: View,
        matcher: SemanticsMatcher,
    ): Bitmap {
        val bounds = composeRule.onNode(matcher).fetchSemanticsNode().boundsInRoot
        val fullBitmap = Bitmap.createBitmap(
            rootView.width.coerceAtLeast(1),
            rootView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }

    private fun rgbColorDistance(a: Color, b: Color): Float {
        val dr = a.red - b.red
        val dg = a.green - b.green
        val db = a.blue - b.blue
        return sqrt(dr * dr + dg * dg + db * db)
    }

    private fun assertBackdropVisibilityForLayout(
        layout: LayoutPack,
        targetTag: String,
        expectBackdropVisible: Boolean,
        headerTag: String? = null,
        expectHeaderBackdropVisible: Boolean = false,
        glassEffectsEnabled: Boolean = true,
        highContrastOverride: Boolean? = null,
        useContrastingFallbackBackdrop: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        var capturedView: View? = null
        var showWaveBackdrop by mutableStateOf(false)

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layout,
                glassEffectsEnabled = glassEffectsEnabled,
                highContrastOverride = highContrastOverride,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    if (showWaveBackdrop) {
                        if (useContrastingFallbackBackdrop) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Magenta),
                            )
                        } else {
                            XmbSilkWaveBackdrop(animate = false)
                        }
                    }
                    content()
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(targetTag).assertIsDisplayed()
        if (headerTag != null) {
            val _ = composeRule.onNodeWithTag(headerTag).assertIsDisplayed()
        }

        val rootView = requireNotNull(capturedView)
        val withoutWaves = renderNodeToBitmap(rootView, targetTag)
        val headerWithoutWaves = headerTag?.let { renderNodeToBitmap(rootView, it) }
        try {
            composeRule.runOnUiThread {
                showWaveBackdrop = true
            }
            composeRule.waitForIdle()
            if (!useContrastingFallbackBackdrop) {
                val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertIsDisplayed()
            }

            val withWaves = renderNodeToBitmap(rootView, targetTag)
            val headerWithWaves = headerTag?.let { renderNodeToBitmap(rootView, it) }
            try {
                if (expectBackdropVisible) {
                    assertFalse(
                        "$targetTag under ${layout.key} must remain translucent so XmbSilkWaveBackdrop pixels show through",
                        withoutWaves.sameAs(withWaves),
                    )
                } else {
                    assertTrue(
                        "$targetTag under ${layout.key} must retain an opaque background fill",
                        withoutWaves.sameAs(withWaves),
                    )
                }
                if (headerWithoutWaves != null && headerWithWaves != null) {
                    if (expectHeaderBackdropVisible) {
                        assertFalse(
                            "$headerTag under ${layout.key} must apply frosted chrome so XmbSilkWaveBackdrop pixels show through",
                            headerWithoutWaves.sameAs(headerWithWaves),
                        )
                    } else {
                        assertTrue(
                            "$headerTag under ${layout.key} must keep its opaque header surface separation",
                            headerWithoutWaves.sameAs(headerWithWaves),
                        )
                    }
                }
            } finally {
                withWaves.recycle()
                headerWithWaves?.recycle()
            }
        } finally {
            withoutWaves.recycle()
            headerWithoutWaves?.recycle()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun settingsScreenExposesXmbSilkWaveBackdropUnderPspXmb() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertBackdropVisibilityForLayout(
            layout = LayoutPacks.PSP_XMB,
            targetTag = "settings_screen_root",
            expectBackdropVisible = true,
        ) {
            SettingsScreen(host = app.host)
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun settingsScreenKeepsOpaqueRootBackgroundUnderNonPspXmbPack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertBackdropVisibilityForLayout(
            layout = LayoutPacks.DEFAULT,
            targetTag = "settings_screen_root",
            expectBackdropVisible = false,
        ) {
            SettingsScreen(host = app.host)
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun persistentRadarMapPaneExposesXmbSilkWaveBackdropUnderPspXmb() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertBackdropVisibilityForLayout(
            layout = LayoutPacks.PSP_XMB,
            targetTag = "persistent_radar_map_pane",
            expectBackdropVisible = true,
            headerTag = "persistent_radar_map_header",
            expectHeaderBackdropVisible = true,
        ) {
            PersistentRadarMapPane(
                host = app.host,
                paneMode = PersistentSidePaneMode.BOTH,
                onCyclePaneMode = {},
                onSelectPaneMode = {},
            )
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun persistentRadarMapHeaderFallsBackToOpaqueUnderPspXmbHighContrast() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertBackdropVisibilityForLayout(
            layout = LayoutPacks.PSP_XMB,
            targetTag = "persistent_radar_map_pane",
            expectBackdropVisible = true,
            headerTag = "persistent_radar_map_header",
            expectHeaderBackdropVisible = false,
            highContrastOverride = true,
            useContrastingFallbackBackdrop = true,
        ) {
            PersistentRadarMapPane(
                host = app.host,
                paneMode = PersistentSidePaneMode.BOTH,
                onCyclePaneMode = {},
                onSelectPaneMode = {},
            )
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun persistentRadarMapHeaderFallsBackToOpaqueWhenGlassEffectsDisabledUnderPspXmb() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertBackdropVisibilityForLayout(
            layout = LayoutPacks.PSP_XMB,
            targetTag = "persistent_radar_map_pane",
            expectBackdropVisible = true,
            headerTag = "persistent_radar_map_header",
            expectHeaderBackdropVisible = false,
            glassEffectsEnabled = false,
        ) {
            PersistentRadarMapPane(
                host = app.host,
                paneMode = PersistentSidePaneMode.BOTH,
                onCyclePaneMode = {},
                onSelectPaneMode = {},
            )
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun persistentRadarMapPaneKeepsOpaqueRootBackgroundUnderNonPspXmbPack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertBackdropVisibilityForLayout(
            layout = LayoutPacks.DEFAULT,
            targetTag = "persistent_radar_map_pane",
            expectBackdropVisible = false,
            headerTag = "persistent_radar_map_header",
            expectHeaderBackdropVisible = false,
        ) {
            PersistentRadarMapPane(
                host = app.host,
                paneMode = PersistentSidePaneMode.BOTH,
                onCyclePaneMode = {},
                onSelectPaneMode = {},
            )
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun sidePaneToggleRailExposesXmbSilkWaveBackdropUnderPspXmb() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertBackdropVisibilityForLayout(
            layout = LayoutPacks.PSP_XMB,
            targetTag = "non_world_side_pane_toggle",
            expectBackdropVisible = true,
        ) {
            NonWorldSplitHost(
                host = app.host,
                destination = NavDestination.FRIENDS,
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                posture = WindowPostureState.FLAT,
                containerOriginInWindow = Offset.Zero,
                containerWidthPx = 411f,
                containerHeightPx = 891f,
                paneMode = PersistentSidePaneMode.BOTH,
                onCyclePaneMode = {},
                onSelectPaneMode = {},
                sidePaneVisible = false,
            ) {
                Box(Modifier.fillMaxSize())
            }
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun sidePaneToggleRailKeepsOpaqueBackgroundUnderDefaultPack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertBackdropVisibilityForLayout(
            layout = LayoutPacks.DEFAULT,
            targetTag = "non_world_side_pane_toggle",
            expectBackdropVisible = false,
        ) {
            NonWorldSplitHost(
                host = app.host,
                destination = NavDestination.FRIENDS,
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                posture = WindowPostureState.FLAT,
                containerOriginInWindow = Offset.Zero,
                containerWidthPx = 411f,
                containerHeightPx = 891f,
                paneMode = PersistentSidePaneMode.BOTH,
                onCyclePaneMode = {},
                onSelectPaneMode = {},
                sidePaneVisible = false,
            ) {
                Box(Modifier.fillMaxSize())
            }
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun sidePaneToggleRailFallsBackToOpaqueWhenGlassEffectsDisabledUnderPspXmb() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertBackdropVisibilityForLayout(
            layout = LayoutPacks.PSP_XMB,
            targetTag = "non_world_side_pane_toggle",
            expectBackdropVisible = false,
            glassEffectsEnabled = false,
        ) {
            NonWorldSplitHost(
                host = app.host,
                destination = NavDestination.FRIENDS,
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                posture = WindowPostureState.FLAT,
                containerOriginInWindow = Offset.Zero,
                containerWidthPx = 411f,
                containerHeightPx = 891f,
                paneMode = PersistentSidePaneMode.BOTH,
                onCyclePaneMode = {},
                onSelectPaneMode = {},
                sidePaneVisible = false,
            ) {
                Box(Modifier.fillMaxSize())
            }
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun sidePaneToggleBarExposesXmbSilkWaveBackdropUnderPspXmb() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 430, right = 411, bottom = 460),
            isSeparating = true,
        )
        assertBackdropVisibilityForLayout(
            layout = LayoutPacks.PSP_XMB,
            targetTag = "non_world_side_pane_toggle",
            expectBackdropVisible = true,
        ) {
            NonWorldSplitHost(
                host = app.host,
                destination = NavDestination.FRIENDS,
                splitMode = SplitCockpitMode.TABLETOP,
                posture = tabletopPosture,
                containerOriginInWindow = Offset.Zero,
                containerWidthPx = 411f,
                containerHeightPx = 891f,
                paneMode = PersistentSidePaneMode.BOTH,
                onCyclePaneMode = {},
                onSelectPaneMode = {},
                sidePaneVisible = false,
            ) {
                Box(Modifier.fillMaxSize())
            }
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun sidePaneToggleBarKeepsOpaqueBackgroundUnderDefaultPack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 430, right = 411, bottom = 460),
            isSeparating = true,
        )
        assertBackdropVisibilityForLayout(
            layout = LayoutPacks.DEFAULT,
            targetTag = "non_world_side_pane_toggle",
            expectBackdropVisible = false,
        ) {
            NonWorldSplitHost(
                host = app.host,
                destination = NavDestination.FRIENDS,
                splitMode = SplitCockpitMode.TABLETOP,
                posture = tabletopPosture,
                containerOriginInWindow = Offset.Zero,
                containerWidthPx = 411f,
                containerHeightPx = 891f,
                paneMode = PersistentSidePaneMode.BOTH,
                onCyclePaneMode = {},
                onSelectPaneMode = {},
                sidePaneVisible = false,
            ) {
                Box(Modifier.fillMaxSize())
            }
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun sidePaneToggleBarFallsBackToOpaqueWhenGlassEffectsDisabledUnderPspXmb() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 430, right = 411, bottom = 460),
            isSeparating = true,
        )
        assertBackdropVisibilityForLayout(
            layout = LayoutPacks.PSP_XMB,
            targetTag = "non_world_side_pane_toggle",
            expectBackdropVisible = false,
            glassEffectsEnabled = false,
        ) {
            NonWorldSplitHost(
                host = app.host,
                destination = NavDestination.FRIENDS,
                splitMode = SplitCockpitMode.TABLETOP,
                posture = tabletopPosture,
                containerOriginInWindow = Offset.Zero,
                containerWidthPx = 411f,
                containerHeightPx = 891f,
                paneMode = PersistentSidePaneMode.BOTH,
                onCyclePaneMode = {},
                onSelectPaneMode = {},
                sidePaneVisible = false,
            ) {
                Box(Modifier.fillMaxSize())
            }
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun opaqueOverflowGuttersInPivotStripAndCrossbarBlendWithSurfaceContainerLowWithoutSurfaceSeam() {
        RuntimeEnvironment.setQualifiers("w320dp-h720dp")
        RuntimeEnvironment.setFontScale(1.5f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val divergingPalettes = listOf("retro_os", "metro_zune").map { key ->
            requireNotNull(Palettes.ALL.find { it.key == key }) { "Missing canonical palette $key" }
        }
        var activePalette by mutableStateOf(divergingPalettes.first())
        var capturedView: View? = null

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(
                palette = activePalette,
                layout = LayoutPacks.PSP_XMB,
                glassEffectsEnabled = false,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(Modifier.width(320.dp).height(720.dp)) {
                        PspXmbShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Region",
                                balance = "L$ 0",
                                isWide = false,
                                viewportWidthDp = 320.dp,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.WORLD,
                                onSelectDestination = {},
                            ),
                        ) {
                            Text("Content")
                        }
                    }
                }
            }
        }

        val rootView = requireNotNull(capturedView)
        for (palette in divergingPalettes) {
            composeRule.runOnUiThread {
                activePalette = palette
            }
            composeRule.waitForIdle()

            val scheme = buildLinkpointColorScheme(palette = palette, layout = LayoutPacks.PSP_XMB)
            assertTrue(
                "Precondition: ${palette.key} must have distinct surface and surfaceContainerLow",
                rgbColorDistance(scheme.surface, scheme.surfaceContainerLow) > 0.05f,
            )

            for (barTag in listOf("shell_psp_xmb_pivot_strip", "shell_psp_xmb_crossbar")) {
                val gutterMatcher = hasTestTag("adaptive_nav_overflow_end") and hasAnyAncestor(hasTestTag(barTag))
                val _ = composeRule.onNode(gutterMatcher).assertIsDisplayed()
                val gutterBitmap = renderMatcherToBitmap(rootView, gutterMatcher)
                try {
                    // Sample the opaque outer end of the horizontal gradient above the centered 16dp chevron.
                    val sampleX = (gutterBitmap.width * 0.85f).roundToInt().coerceIn(0, gutterBitmap.width - 1)
                    val sampleY = (gutterBitmap.height * 0.15f).roundToInt().coerceIn(0, gutterBitmap.height - 1)
                    val sampledColor = Color(gutterBitmap.getPixel(sampleX, sampleY))
                    val distToContainerLow = rgbColorDistance(sampledColor, scheme.surfaceContainerLow)
                    val distToSurface = rgbColorDistance(sampledColor, scheme.surface)
                    assertTrue(
                        "${palette.key} $barTag end overflow fade pixel ($sampledColor) must blend with " +
                            "surfaceContainerLow (${scheme.surfaceContainerLow}, dist=$distToContainerLow) " +
                            "rather than surface (${scheme.surface}, dist=$distToSurface)",
                        distToContainerLow <= 0.04f && distToContainerLow < distToSurface,
                    )
                } finally {
                    gutterBitmap.recycle()
                }
            }
        }
    }

    @Test
    fun portraitLargeFontScaleCollapsesHeaderToSingleLineWhileKeepingPivotStripAccessible() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var fontScale by mutableFloatStateOf(1.0f)
        var selectedDestination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                    Box(Modifier.width(360.dp).height(800.dp)) {
                        PspXmbShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Ahern",
                                balance = "L$ 0",
                                isWide = false,
                                viewportWidthDp = 360.dp,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = { selectedDestination = it },
                                layout = LayoutPacks.PSP_XMB,
                            ),
                        ) {
                            Text("Content")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1.0x: header shows both title and subtitle, and portrait pivot strip is visible.
        val _ = composeRule.onNodeWithText("World").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Ahern").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_psp_xmb_pivot_strip").assertIsDisplayed()
        val titleSlot10Top = composeRule.onNodeWithTag("shell_header_title_slot")
            .getUnclippedBoundsInRoot().top

        // 1.5x: header collapses to single line (hides subtitle) and tightens top padding, while keeping pivot strip visible.
        composeRule.runOnIdle { fontScale = 1.5f }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("World").assertIsDisplayed()
        composeRule.onNodeWithText("Ahern").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_psp_xmb_pivot_strip").assertIsDisplayed()
        val titleSlot15Top = composeRule.onNodeWithTag("shell_header_title_slot")
            .getUnclippedBoundsInRoot().top
        assertTrue(
            "At 1.5x, tightened vertical header padding must pull title slot closer to top (1.5x=$titleSlot15Top, 1.0x=$titleSlot10Top)",
            titleSlot15Top <= titleSlot10Top,
        )

        // 2.0x: header remains collapsed to single line and portrait pivot strip stays displayed and interactive.
        composeRule.runOnIdle { fontScale = 2.0f }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("World").assertIsDisplayed()
        composeRule.onNodeWithText("Ahern").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_psp_xmb_pivot_strip").assertIsDisplayed()
        val secondPivotDest = NavigationLayoutProjection.DEFAULT.pivotItems.first { it != NavDestination.WORLD }
        val _ = composeRule.onNodeWithTag("xmb_pivot_tab_${secondPivotDest.testTagKey}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Portrait pivot strip must remain interactive at 2.0x font scale",
            secondPivotDest,
            selectedDestination,
        )
    }

    private fun assertPivotStripScrollsWithoutLabelEllipsis(
        app: TestLinkpointApp,
        scenarioLabel: String,
    ) {
        val horizontalScrollMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
        val _ = composeRule.onNode(
            hasTestTag("shell_psp_xmb_pivot_strip") and hasAnyDescendant(horizontalScrollMatcher),
            useUnmergedTree = true,
        ).assertExists()

        for (dest in NavigationLayoutProjection.DEFAULT.pivotItems) {
            val tabTag = "xmb_pivot_tab_${dest.testTagKey}"
            val tabInteraction = composeRule.onNodeWithTag(tabTag)
            val _ = tabInteraction.assertExists()
            val _ = tabInteraction.performScrollTo()
            composeRule.waitForIdle()

            val expectedLabel = app.getString(dest.labelRes)
            val textNode = composeRule.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and
                    hasAnyAncestor(hasTestTag(tabTag)),
                useUnmergedTree = true,
            ).fetchSemanticsNode()
            val layoutResults = mutableListOf<TextLayoutResult>()
            val _ = textNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layoutResults)
            assertTrue(
                "$scenarioLabel: expected TextLayoutResult for pivot tab ${dest.name}",
                layoutResults.isNotEmpty(),
            )
            val layoutResult = layoutResults.first()
            assertEquals(
                "$scenarioLabel: pivot tab ${dest.name} must render full localized label",
                expectedLabel,
                layoutResult.layoutInput.text.text,
            )
            assertEquals(
                "$scenarioLabel: pivot tab ${dest.name} ('$expectedLabel') must render on a single line",
                1,
                layoutResult.lineCount,
            )
            assertFalse(
                "$scenarioLabel: pivot tab ${dest.name} ('$expectedLabel') must not truncate with ellipsis",
                layoutResult.isLineEllipsized(0),
            )
            assertFalse(
                "$scenarioLabel: pivot tab ${dest.name} ('$expectedLabel') must not overflow vertically",
                layoutResult.didOverflowHeight,
            )
            assertEquals(
                "$scenarioLabel: pivot tab ${dest.name} ('$expectedLabel') must render all characters without clipping",
                expectedLabel.length,
                layoutResult.getLineEnd(0, visibleEnd = true),
            )
            assertTrue(
                "$scenarioLabel: pivot tab ${dest.name} ('$expectedLabel') line width (${layoutResult.getLineRight(0)}) must fit within measured width (${layoutResult.size.width})",
                layoutResult.getLineRight(0) <= layoutResult.size.width + 0.5f,
            )
        }
    }

    @Test
    fun pivotStripScrollsWithoutEllipsisAt380dpViewportDefaultFontScale() {
        RuntimeEnvironment.setQualifiers("w380dp-h800dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(Modifier.width(380.dp).height(800.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = false,
                            viewportWidthDp = 380.dp,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = LayoutPacks.PSP_XMB,
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertPivotStripScrollsWithoutLabelEllipsis(app, "380dp @ 1.0x")
    }

    @Test
    fun pivotStripScrollsWithoutEllipsisAt411dpViewportWith115FontScale() {
        RuntimeEnvironment.setQualifiers("w411dp-h891dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.15f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                    Box(Modifier.width(411.dp).height(891.dp)) {
                        PspXmbShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Region",
                                balance = "L$ 0",
                                isWide = false,
                                viewportWidthDp = 411.dp,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.WORLD,
                                onSelectDestination = {},
                                layout = LayoutPacks.PSP_XMB,
                            ),
                        ) {
                            Text("Content")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertPivotStripScrollsWithoutLabelEllipsis(app, "411dp @ 1.15x")
    }

    @Test
    fun pivotStripScrollsWithoutEllipsisIn780dpBookFoldableLeadingPane() {
        RuntimeEnvironment.setQualifiers("w780dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val density = composeRule.density.density
        val hingeLeftPx = ((780f * 0.5f - 16f * 0.5f) * density).toInt()
        val hingeRightPx = ((780f * 0.5f + 16f * 0.5f) * density).toInt()
        val heightPx = (900f * density).toInt()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
            hingeBoundsPx = HingeBoundsPx(
                left = hingeLeftPx,
                top = 0,
                right = hingeRightPx,
                bottom = heightPx,
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                    Box(Modifier.width(780.dp).height(900.dp)) {
                        PspXmbShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Region",
                                balance = "L$ 0",
                                isWide = false,
                                viewportWidthDp = 780.dp,
                                splitMode = SplitCockpitMode.BOOK,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.WORLD,
                                onSelectDestination = {},
                                layout = LayoutPacks.PSP_XMB,
                            ),
                        ) {
                            Text("Content")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val pivotStripBounds = composeRule
            .onNodeWithTag("shell_psp_xmb_pivot_strip", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "780dp BOOK pivot strip width (${pivotStripBounds.width}) must fit within padded leading pane (<= 350.dp)",
            pivotStripBounds.width <= 351.dp,
        )
        assertPivotStripScrollsWithoutLabelEllipsis(app, "780dp BOOK leading pane @ 1.0x")
    }

    @Test
    fun compactModeProjectsHiddenRadarToFriendsAcrossPivotStripDotAxisAndBottomCrossbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val defaultProjection = NavigationLayoutProjection.DEFAULT
        val customWithRadarProjection = NavigationLayoutProjection(
            pivotItems = listOf(
                NavDestination.WORLD,
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.RADAR,
            ),
        )
        var selected by mutableStateOf(NavDestination.WORLD)
        var navLayout by mutableStateOf(defaultProjection)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(Modifier.width(412.dp).height(840.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = false,
                            viewportWidthDp = 412.dp,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selected,
                            onSelectDestination = { selected = it },
                            navLayout = navLayout,
                            layout = LayoutPacks.PSP_XMB,
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Selecting RADAR (absent from default pivotItems) highlights FRIENDS on the top pivot strip,
        // dot axis, and bottom compact crossbar in unison.
        composeRule.runOnUiThread { selected = NavDestination.RADAR }
        composeRule.waitForIdle()

        assertEquals(
            true,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.FRIENDS.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        assertEquals(
            false,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.WORLD.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        val _ = composeRule
            .onNodeWithTag("xmb_pivot_active_bar_${NavDestination.FRIENDS.testTagKey}", useUnmergedTree = true)
            .assertExists()
        assertEquals(
            true,
            composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )

        val friendsDotWidth = composeRule
            .onNodeWithTag("xmb_pivot_dot_${NavDestination.FRIENDS.testTagKey}")
            .getUnclippedBoundsInRoot().width
        val worldDotWidth = composeRule
            .onNodeWithTag("xmb_pivot_dot_${NavDestination.WORLD.testTagKey}")
            .getUnclippedBoundsInRoot().width
        assertTrue(
            "Projected FRIENDS dot ($friendsDotWidth) should be wider than inactive WORLD dot ($worldDotWidth)",
            friendsDotWidth > worldDotWidth,
        )

        // When a custom layout explicitly includes RADAR in pivotItems, RADAR selects itself
        // directly on the pivot strip and dot axis while the bottom crossbar still projects to FRIENDS.
        composeRule.runOnUiThread { navLayout = customWithRadarProjection }
        composeRule.waitForIdle()

        assertEquals(
            true,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.RADAR.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        assertEquals(
            false,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.FRIENDS.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        val _ = composeRule
            .onNodeWithTag("xmb_pivot_active_bar_${NavDestination.RADAR.testTagKey}", useUnmergedTree = true)
            .assertExists()
        assertEquals(
            true,
            composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        val radarDotWidth = composeRule
            .onNodeWithTag("xmb_pivot_dot_${NavDestination.RADAR.testTagKey}")
            .getUnclippedBoundsInRoot().width
        val inactiveFriendsDotWidth = composeRule
            .onNodeWithTag("xmb_pivot_dot_${NavDestination.FRIENDS.testTagKey}")
            .getUnclippedBoundsInRoot().width
        assertTrue(
            "Direct RADAR dot ($radarDotWidth) should be wider than inactive FRIENDS dot ($inactiveFriendsDotWidth)",
            radarDotWidth > inactiveFriendsDotWidth,
        )
    }
}
