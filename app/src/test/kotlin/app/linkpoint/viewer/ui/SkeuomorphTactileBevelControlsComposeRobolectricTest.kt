package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import app.linkpoint.viewer.ui.components.THEMED_TAB_ROW_INDICATOR_TAG
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedStackedTrack
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.TrackSegment
import app.linkpoint.viewer.ui.components.resolveSkeuomorphRecessedLighting
import app.linkpoint.viewer.ui.components.skeuomorphRecessedWellBrush
import app.linkpoint.viewer.ui.components.usesSkeuomorphTactileBevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SkeuomorphTactileBevelControlsComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun lightPalette() = Palettes.ALL.first { it.light }

    private fun darkPalette() = Palettes.ALL.first { !it.light }

    private fun collectRoundedBevels(node: SemanticsNode): List<RoundedTactileBevelElement> {
        val out = mutableListOf<RoundedTactileBevelElement>()
        fun walk(current: SemanticsNode) {
            current.layoutInfo.getModifierInfo().forEach { info ->
                val mod = info.modifier
                if (mod is RoundedTactileBevelElement) {
                    out += mod
                }
            }
        }
        walk(node)
        if (out.isEmpty()) {
            node.parent?.let(::walk)
        }
        return out
    }

    @Test
    fun usesSkeuomorphTactileBevelReturnsTrueOnlyForSkeuomorphAcrossAllLayoutPacks() {
        for (palette in listOf(lightPalette(), darkPalette())) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                val expected = pack.navChrome == NavChrome.SKEUOMORPH
                assertEquals(
                    "usesSkeuomorphTactileBevel() mismatch for pack=${pack.key} light=${palette.light}",
                    expected,
                    look.usesSkeuomorphTactileBevel(),
                )
            }
        }
    }

    @Test
    fun skeuomorphRecessedWellBrushResolvesAcrossLightAndDarkPalettes() {
        for (palette in listOf(lightPalette(), darkPalette())) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
            val lighting = resolveSkeuomorphRecessedLighting(
                isLight = extra.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = extra.specularHighlight,
            )
            assertTrue("topShadowColor must be translucent (${palette.key})", lighting.topShadowColor.alpha in 0.1f..0.5f)
            assertTrue("bottomCatchlightColor must be translucent (${palette.key})", lighting.bottomCatchlightColor.alpha in 0.1f..0.5f)
            assertNotNull("skeuomorphRecessedWellBrush must resolve (${palette.key})", skeuomorphRecessedWellBrush(lighting))
        }
    }

    @Test
    fun segmentedSubViewBarRendersRecessedTrackAndRaisedSunkenPressedSegmentsUnderSkeuomorph() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        var selectedId by mutableStateOf("all")
        val entries = listOf(
            SubViewEntry(id = "all", label = "All Items"),
            SubViewEntry(id = "worn", label = "Worn"),
            SubViewEntry(id = "recent", label = "Recent"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = pack) {
                ThemedSegmentedSubViewBar(
                    entries = entries,
                    selectedId = selectedId,
                    onSelect = { selectedId = it },
                    testTagProvider = { "seg_${it.id}" },
                )
            }
        }

        composeRule.waitForIdle()
        val barNode = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
            .fetchSemanticsNode()
        val firstSegmentNode = composeRule.onNodeWithTag("seg_all", useUnmergedTree = true)
            .fetchSemanticsNode()
        val containerRoundedBevels = mutableListOf<RoundedTactileBevelElement>()
        val containerSharpBevels = mutableListOf<Bevel3DFrameElement>()
        var currentLayout: LayoutInfo? = firstSegmentNode.layoutInfo.parentInfo
        while (currentLayout != null) {
            currentLayout.getModifierInfo().forEach { info ->
                info.modifier.foldIn(Unit) { _, element ->
                    when (element) {
                        is RoundedTactileBevelElement -> containerRoundedBevels += element
                        is Bevel3DFrameElement -> containerSharpBevels += element
                    }
                }
            }
            if (currentLayout == barNode.layoutInfo) break
            currentLayout = currentLayout.parentInfo
        }
        assertEquals(
            "Segmented bar container subtree must install exactly one RoundedTactileBevelElement",
            1,
            containerRoundedBevels.size,
        )
        assertTrue(
            "Segmented bar container bevel must be sunken (raised = false)",
            !containerRoundedBevels.single().raised,
        )
        assertTrue(
            "Segmented bar container subtree must install zero raised RoundedTactileBevelElements",
            containerRoundedBevels.none { it.raised },
        )
        assertTrue(
            "Skeuomorph segmented bar container subtree must install zero Bevel3DFrameElements",
            containerSharpBevels.isEmpty(),
        )
        val barBevels = collectRoundedBevels(composeRule.onNodeWithTag("themed_segmented_subview_bar").fetchSemanticsNode())
        assertTrue("Segmented bar track must apply recessed RoundedTactileBevelElement", barBevels.any { !it.raised })

        val activeBevels = collectRoundedBevels(composeRule.onNodeWithTag("seg_all").fetchSemanticsNode())
        assertTrue("Selected segment must be sunken (raised = false)", activeBevels.any { !it.raised })

        val inactiveNode = composeRule.onNodeWithTag("seg_worn")
        val idleInactiveBevels = collectRoundedBevels(inactiveNode.fetchSemanticsNode())
        assertTrue("Unselected segment must be raised (raised = true)", idleInactiveBevels.any { it.raised })

        val _ = inactiveNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        val pressedBevels = collectRoundedBevels(inactiveNode.fetchSemanticsNode())
        assertTrue("Pressed segment must depress (raised = false)", pressedBevels.any { !it.raised })

        val _ = inactiveNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals("Releasing touch on segment selects it", "worn", selectedId)

        composeRule.runOnUiThread { pack = LayoutPacks.WIN95 }
        composeRule.waitForIdle()
        assertTrue(
            "WIN95_CLASSIC must not install Skeuomorph RoundedTactileBevelElement on segmented bar",
            collectRoundedBevels(composeRule.onNodeWithTag("seg_all").fetchSemanticsNode()).isEmpty(),
        )

        composeRule.runOnUiThread { pack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()
        assertTrue(
            "Non-bevel pack must not install RoundedTactileBevelElement on segmented bar",
            collectRoundedBevels(composeRule.onNodeWithTag("seg_all").fetchSemanticsNode()).isEmpty(),
        )
    }

    @Test
    fun textFieldRendersRecessedWellWithoutClippingLabelsPlaceholdersOrErrors() {
        var useLight by mutableStateOf(true)
        var text by mutableStateOf("")
        var isError by mutableStateOf(false)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = LayoutPacks.SKEUOMORPH) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier.fillMaxWidth().testTag("skeuo_text_field"),
                        label = { Text("Filter inventory") },
                        placeholder = { Text("Search items...") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        isError = isError,
                        errorMessage = if (isError) "Invalid filter syntax" else null,
                        singleLine = true,
                    )
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                useLight = light
                isError = false
            }
            composeRule.waitForIdle()

            val fieldNode = composeRule.onNodeWithTag("skeuo_text_field")
            val _ = fieldNode.assertExists().assertIsDisplayed()
            val bevels = collectRoundedBevels(fieldNode.fetchSemanticsNode())
            assertTrue(
                "ThemedTextField must render recessed RoundedTactileBevelElement(raised = false, drawRim = false) (light=$light)",
                bevels.any { !it.raised && !it.drawRim },
            )
            val _ = composeRule.onNodeWithText("Filter inventory").assertIsDisplayed()

            composeRule.runOnUiThread { isError = true }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Invalid filter syntax").assertIsDisplayed()
            val bounds = fieldNode.getBoundsInRoot()
            assertTrue("Error text field must maintain positive unclipped bounds (light=$light)", bounds.width > 0.dp && bounds.height >= 48.dp)
        }
    }

    @Test
    fun chipRendersRaisedUnselectedSunkenSelectedAndPressedBevelsUnderSkeuomorph() {
        var selected by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = LayoutPacks.SKEUOMORPH) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedChip(
                        onClick = { selected = !selected },
                        label = { Text("Objects") },
                        selected = selected,
                        modifier = Modifier.testTag("skeuo_chip"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val chipNode = composeRule.onNodeWithTag("skeuo_chip")
        val _ = chipNode.assertExists().assertIsDisplayed()
        val chipTouchHeightPx = chipNode.fetchSemanticsNode().touchBoundsInRoot.height
        val minTouchPx = with(composeRule.density) { 48.dp.toPx() }
        assertTrue(
            "Chip touch target must be >= 48.dp (got ${chipTouchHeightPx}px vs ${minTouchPx}px)",
            chipTouchHeightPx >= minTouchPx - 0.5f,
        )
        assertTrue("Unselected chip must be raised", collectRoundedBevels(chipNode.fetchSemanticsNode()).any { it.raised })

        val _ = chipNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Pressed chip must depress (raised = false)", collectRoundedBevels(chipNode.fetchSemanticsNode()).any { !it.raised })

        val _ = chipNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertTrue("Clicking chip toggles selection", selected)
        assertTrue("Selected chip must remain sunken (raised = false)", collectRoundedBevels(chipNode.fetchSemanticsNode()).any { !it.raised })
    }

    @Test
    fun tabRowAndTabRenderRecessedContainerAndRaisedSunkenPressedTabsUnderSkeuomorph() {
        var selectedTab by mutableIntStateOf(0)
        var selectedScrollableTab by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = LayoutPacks.SKEUOMORPH) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedTabRow(
                        selectedTabIndex = selectedTab,
                        modifier = Modifier.testTag("skeuo_tab_row"),
                    ) {
                        ThemedTab(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            text = { Text("Folders") },
                            modifier = Modifier.testTag("skeuo_tab_0"),
                        )
                        ThemedTab(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            text = { Text("Library") },
                            modifier = Modifier.testTag("skeuo_tab_1"),
                        )
                    }
                    ThemedTabRow(
                        selectedTabIndex = selectedScrollableTab,
                        scrollable = true,
                        modifier = Modifier.testTag("skeuo_scrollable_tab_row"),
                    ) {
                        ThemedTab(
                            selected = selectedScrollableTab == 0,
                            onClick = { selectedScrollableTab = 0 },
                            text = { Text("Nearby") },
                            modifier = Modifier.testTag("skeuo_scrollable_tab_0"),
                        )
                        ThemedTab(
                            selected = selectedScrollableTab == 1,
                            onClick = { selectedScrollableTab = 1 },
                            text = { Text("Friends") },
                            modifier = Modifier.testTag("skeuo_scrollable_tab_1"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val rowBevels = collectRoundedBevels(composeRule.onNodeWithTag("skeuo_tab_row").fetchSemanticsNode())
        assertTrue("ThemedTabRow must render recessed RoundedTactileBevelElement", rowBevels.any { !it.raised })
        val scrollableRowBevels = collectRoundedBevels(composeRule.onNodeWithTag("skeuo_scrollable_tab_row").fetchSemanticsNode())
        assertTrue("Scrollable ThemedTabRow must render recessed RoundedTactileBevelElement", scrollableRowBevels.any { !it.raised })

        composeRule.onNode(
            hasTestTag(THEMED_TAB_ROW_INDICATOR_TAG) and hasAnyAncestor(hasTestTag("skeuo_tab_row")),
            useUnmergedTree = true,
        ).assertDoesNotExist()
        composeRule.onNode(
            hasTestTag(THEMED_TAB_ROW_INDICATOR_TAG) and hasAnyAncestor(hasTestTag("skeuo_scrollable_tab_row")),
            useUnmergedTree = true,
        ).assertDoesNotExist()

        val tab0Node = composeRule.onNodeWithTag("skeuo_tab_0")
        val tab1Node = composeRule.onNodeWithTag("skeuo_tab_1")
        val scrollableTab0Node = composeRule.onNodeWithTag("skeuo_scrollable_tab_0")
        val scrollableTab1Node = composeRule.onNodeWithTag("skeuo_scrollable_tab_1")
        assertTrue("Tab touch target must be >= 48.dp", tab0Node.getBoundsInRoot().height >= 48.dp)
        assertTrue("Scrollable tab touch target must be >= 48.dp", scrollableTab0Node.getBoundsInRoot().height >= 48.dp)

        val tab0Bevels = collectRoundedBevels(tab0Node.fetchSemanticsNode())
        val tab1Bevels = collectRoundedBevels(tab1Node.fetchSemanticsNode())
        val scrollableTab0Bevels = collectRoundedBevels(scrollableTab0Node.fetchSemanticsNode())
        val scrollableTab1Bevels = collectRoundedBevels(scrollableTab1Node.fetchSemanticsNode())
        assertTrue("Selected tab must be sunken", tab0Bevels.any { !it.raised })
        assertTrue("Unselected tab must be raised", tab1Bevels.any { it.raised })
        assertTrue("Selected scrollable tab must be sunken", scrollableTab0Bevels.any { !it.raised })
        assertTrue("Unselected scrollable tab must be raised", scrollableTab1Bevels.any { it.raised })
        for ((label, bevels) in listOf(
            "skeuo_tab_0" to tab0Bevels,
            "skeuo_tab_1" to tab1Bevels,
            "skeuo_scrollable_tab_0" to scrollableTab0Bevels,
            "skeuo_scrollable_tab_1" to scrollableTab1Bevels,
        )) {
            assertTrue("$label must install RoundedTactileBevelElement", bevels.isNotEmpty())
            assertTrue(
                "$label bevel corner radii must match 8.dp navIndicatorRadius",
                bevels.all { it.cornerRadius == 8.dp && it.bottomCornerRadius == 8.dp },
            )
        }

        val _ = tab1Node.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Pressed unselected tab must depress", collectRoundedBevels(tab1Node.fetchSemanticsNode()).any { !it.raised })

        val _ = tab1Node.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals("Releasing tab selects it", 1, selectedTab)
        assertTrue("Newly selected tab must be sunken", collectRoundedBevels(tab1Node.fetchSemanticsNode()).any { !it.raised })
        assertTrue("Previously selected tab must return to raised", collectRoundedBevels(tab0Node.fetchSemanticsNode()).any { it.raised })
    }

    @Test
    fun iconButtonsRenderBevelOnVisibleContainersAndInvertOnToggleOrPress() {
        var checked by mutableStateOf(false)
        var tonalClicks by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = LayoutPacks.SKEUOMORPH) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedIconButton(
                        onClick = { checked = !checked },
                        checked = checked,
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        ),
                        modifier = Modifier.testTag("skeuo_icon_visible"),
                    ) {
                        Icon(Icons.Filled.Menu, contentDescription = "Menu")
                    }
                    ThemedIconButton(
                        onClick = {},
                        modifier = Modifier.testTag("skeuo_icon_transparent"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More")
                    }
                    ThemedFilledTonalIconButton(
                        onClick = { tonalClicks += 1 },
                        modifier = Modifier.testTag("skeuo_tonal_icon"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Options")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val visibleIconNode = composeRule.onNodeWithTag("skeuo_icon_visible")
        val transparentIconNode = composeRule.onNodeWithTag("skeuo_icon_transparent")
        val tonalIconNode = composeRule.onNodeWithTag("skeuo_tonal_icon")

        assertTrue("Visible icon button must be >= 48.dp", visibleIconNode.getBoundsInRoot().height >= 48.dp)
        assertTrue("Tonal icon button must be >= 48.dp", tonalIconNode.getBoundsInRoot().height >= 48.dp)
        assertTrue("Idle visible ThemedIconButton must be raised", collectRoundedBevels(visibleIconNode.fetchSemanticsNode()).any { it.raised })
        assertTrue(
            "Transparent ThemedIconButton without container must not install bevel",
            collectRoundedBevels(transparentIconNode.fetchSemanticsNode()).isEmpty(),
        )
        assertTrue("Idle ThemedFilledTonalIconButton must be raised", collectRoundedBevels(tonalIconNode.fetchSemanticsNode()).any { it.raised })

        val _ = visibleIconNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Checked ThemedIconButton must become sunken", collectRoundedBevels(visibleIconNode.fetchSemanticsNode()).any { !it.raised })

        val _ = tonalIconNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Pressed ThemedFilledTonalIconButton must depress", collectRoundedBevels(tonalIconNode.fetchSemanticsNode()).any { !it.raised })

        val _ = tonalIconNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(1, tonalClicks)
        assertTrue("Released ThemedFilledTonalIconButton must return to raised", collectRoundedBevels(tonalIconNode.fetchSemanticsNode()).any { it.raised })
    }

    @Test
    fun linearAndStackedTracksRenderRecessedGrooveUnderSkeuomorphOnly() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        var useLight by mutableStateOf(true)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = pack) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ThemedLinearTrack(
                        progress = 0.68f,
                        height = 12.dp,
                        contentDescription = "Cache Usage",
                        modifier = Modifier.testTag("skeuo_linear_track"),
                    )
                    ThemedStackedTrack(
                        segments = listOf(
                            TrackSegment(0.34f, MaterialTheme.colorScheme.primaryContainer),
                            TrackSegment(0.22f, MaterialTheme.colorScheme.secondary),
                            TrackSegment(0.14f, MaterialTheme.colorScheme.tertiaryContainer),
                        ),
                        height = 18.dp,
                        modifier = Modifier.testTag("skeuo_stacked_track"),
                    )
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                pack = LayoutPacks.SKEUOMORPH
                useLight = light
            }
            composeRule.waitForIdle()

            val linearNode = composeRule.onNodeWithTag("skeuo_linear_track").fetchSemanticsNode()
            val stackedNode = composeRule.onNodeWithTag("skeuo_stacked_track").fetchSemanticsNode()

            assertEquals(
                ProgressBarRangeInfo(0.68f, 0f..1f),
                linearNode.config[SemanticsProperties.ProgressBarRangeInfo],
            )
            assertTrue(
                "ThemedLinearTrack must apply recessed RoundedTactileBevelElement (light=$light)",
                collectRoundedBevels(linearNode).any { !it.raised && !it.drawRim },
            )
            assertTrue(
                "ThemedStackedTrack must apply recessed RoundedTactileBevelElement (light=$light)",
                collectRoundedBevels(stackedNode).any { !it.raised && !it.drawRim },
            )
        }

        composeRule.runOnUiThread { pack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()
        assertTrue(
            "Non-Skeuomorph ThemedLinearTrack must not install RoundedTactileBevelElement",
            collectRoundedBevels(composeRule.onNodeWithTag("skeuo_linear_track").fetchSemanticsNode()).isEmpty(),
        )
        assertTrue(
            "Non-Skeuomorph ThemedStackedTrack must not install RoundedTactileBevelElement",
            collectRoundedBevels(composeRule.onNodeWithTag("skeuo_stacked_track").fetchSemanticsNode()).isEmpty(),
        )
    }
}
