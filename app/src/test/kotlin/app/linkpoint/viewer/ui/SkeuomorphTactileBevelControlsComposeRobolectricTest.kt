package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.layout.ModifierInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.DesktopMenuBarTrigger
import app.linkpoint.viewer.ui.components.DesktopTaskbarToggleButton
import app.linkpoint.viewer.ui.components.DesktopTaskbarWindowPill
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.SkinRadioIndicator
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.SkinSwitchIndicator
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.THEMED_TAB_ROW_INDICATOR_TAG
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedStackedTrack
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.TrackSegment
import app.linkpoint.viewer.ui.components.resolveSkeuomorphRecessedLighting
import app.linkpoint.viewer.ui.components.shouldDrawDesktopChromeInteractiveBorder
import app.linkpoint.viewer.ui.components.skeuomorphRecessedWellBrush
import app.linkpoint.viewer.ui.components.usesSkeuomorphTactileBevel
import kotlinx.coroutines.flow.MutableStateFlow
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

@RunWith(RobolectricTestRunner::class)
class SkeuomorphTactileBevelControlsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    private fun collectBevelElementsBetween(
        descendantTag: String,
        ancestorTag: String,
    ): Pair<List<RoundedTactileBevelElement>, List<Bevel3DFrameElement>> {
        val ancestorLayout = composeRule
            .onNodeWithTag(ancestorTag, useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
        val descendantLayout = composeRule
            .onNodeWithTag(descendantTag, useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
        val rounded = mutableListOf<RoundedTactileBevelElement>()
        val sharp = mutableListOf<Bevel3DFrameElement>()
        var current: LayoutInfo? = descendantLayout
        while (current != null) {
            current.getModifierInfo().forEach { info ->
                info.modifier.foldIn(Unit) { _, element ->
                    when (element) {
                        is RoundedTactileBevelElement -> rounded += element
                        is Bevel3DFrameElement -> sharp += element
                    }
                }
            }
            if (current == ancestorLayout) break
            current = current.parentInfo
        }
        return rounded to sharp
    }

    private fun collectSharpBevels(node: SemanticsNode): List<Bevel3DFrameElement> {
        val out = mutableListOf<Bevel3DFrameElement>()
        fun walk(current: SemanticsNode) {
            current.layoutInfo.getModifierInfo().forEach { info ->
                info.modifier.foldIn(Unit) { _, element ->
                    if (element is Bevel3DFrameElement) {
                        out += element
                    }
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
                surfaceContainerLowest = cs.surfaceContainerLowest,
                scrim = cs.scrim,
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
    fun chipCheckedAndActiveBevelPolarityAndPrecedenceUnderSkeuomorph() {
        var checked by mutableStateOf(false)
        var active by mutableStateOf(false)
        var precedenceChecked by mutableStateOf(false)
        var precedenceActive by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = LayoutPacks.SKEUOMORPH) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemedChip(
                            onClick = { checked = !checked },
                            label = { Text("Checked") },
                            checked = checked,
                            modifier = Modifier.testTag("skeuo_chip_checked"),
                        )
                        ThemedChip(
                            onClick = { active = !active },
                            label = { Text("Active") },
                            active = active,
                            modifier = Modifier.testTag("skeuo_chip_active"),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemedChip(
                            onClick = {},
                            label = { Text("Precedence") },
                            checked = precedenceChecked,
                            active = precedenceActive,
                            modifier = Modifier.testTag("skeuo_chip_precedence"),
                        )
                        ThemedChip(
                            onClick = {},
                            label = { Text("DisabledInactive") },
                            active = false,
                            enabled = false,
                            modifier = Modifier.testTag("skeuo_chip_disabled_inactive"),
                        )
                        ThemedChip(
                            onClick = {},
                            label = { Text("DisabledActive") },
                            active = true,
                            enabled = false,
                            modifier = Modifier.testTag("skeuo_chip_disabled_active"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val checkedNode = composeRule.onNodeWithTag("skeuo_chip_checked")
        val _ = checkedNode.assertExists().assertIsDisplayed()
        assertTrue("checked = false chip must be raised", collectRoundedBevels(checkedNode.fetchSemanticsNode()).any { it.raised })

        val _ = checkedNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Pressed unchecked chip must depress (raised = false)", collectRoundedBevels(checkedNode.fetchSemanticsNode()).any { !it.raised })

        val _ = checkedNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertTrue("Clicking checked chip toggles checked state", checked)
        assertTrue("checked = true chip must be sunken (raised = false)", collectRoundedBevels(checkedNode.fetchSemanticsNode()).any { !it.raised })

        val activeNode = composeRule.onNodeWithTag("skeuo_chip_active")
        val _ = activeNode.assertExists().assertIsDisplayed()
        assertTrue("active = false chip must be raised", collectRoundedBevels(activeNode.fetchSemanticsNode()).any { it.raised })

        val _ = activeNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Pressed inactive chip must depress (raised = false)", collectRoundedBevels(activeNode.fetchSemanticsNode()).any { !it.raised })

        val _ = activeNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertTrue("Clicking active chip toggles active state", active)
        assertTrue("active = true chip must be sunken (raised = false)", collectRoundedBevels(activeNode.fetchSemanticsNode()).any { !it.raised })

        val precedenceNode = composeRule.onNodeWithTag("skeuo_chip_precedence")
        val _ = precedenceNode.assertExists().assertIsDisplayed()
        assertTrue(
            "checked = false with active = true must stay raised because effectiveSelected takes precedence over active",
            collectRoundedBevels(precedenceNode.fetchSemanticsNode()).any { it.raised },
        )

        composeRule.runOnUiThread {
            precedenceChecked = true
            precedenceActive = false
        }
        composeRule.waitForIdle()
        assertTrue(
            "checked = true with active = false must be sunken (raised = false)",
            collectRoundedBevels(precedenceNode.fetchSemanticsNode()).any { !it.raised },
        )

        val disabledInactiveBevels = collectRoundedBevels(
            composeRule.onNodeWithTag("skeuo_chip_disabled_inactive").fetchSemanticsNode(),
        )
        assertTrue(
            "Disabled inactive chip must preserve enabled = false and remain raised",
            disabledInactiveBevels.any { it.raised && !it.enabled },
        )

        val disabledActiveBevels = collectRoundedBevels(
            composeRule.onNodeWithTag("skeuo_chip_disabled_active").fetchSemanticsNode(),
        )
        assertTrue(
            "Disabled active chip must preserve enabled = false and remain sunken",
            disabledActiveBevels.any { !it.raised && !it.enabled },
        )
    }

    @Test
    fun stringLabelChipOverloadCheckedAndActiveBevelPolarityUnderSkeuomorph() {
        var checked by mutableStateOf(false)
        var active by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = LayoutPacks.SKEUOMORPH) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedChip(
                        label = "Filter",
                        onClick = { checked = !checked },
                        checked = checked,
                        modifier = Modifier.testTag("skeuo_string_chip_checked"),
                    )
                    ThemedChip(
                        label = "Mode",
                        onClick = { active = !active },
                        active = active,
                        modifier = Modifier.testTag("skeuo_string_chip_active"),
                    )
                    ThemedChip(
                        label = "Override",
                        onClick = {},
                        checked = false,
                        active = true,
                        modifier = Modifier.testTag("skeuo_string_chip_precedence"),
                    )
                }
            }
        }

        composeRule.waitForIdle()

        val checkedNode = composeRule.onNodeWithTag("skeuo_string_chip_checked")
        assertTrue(
            "String-label chip with checked = false must be raised",
            collectRoundedBevels(checkedNode.fetchSemanticsNode()).any { it.raised },
        )
        val _ = checkedNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Clicking string-label checked chip toggles checked state", checked)
        assertTrue(
            "String-label chip with checked = true must be sunken (raised = false)",
            collectRoundedBevels(checkedNode.fetchSemanticsNode()).any { !it.raised },
        )

        val activeNode = composeRule.onNodeWithTag("skeuo_string_chip_active")
        assertTrue(
            "String-label chip with active = false must be raised",
            collectRoundedBevels(activeNode.fetchSemanticsNode()).any { it.raised },
        )
        val _ = activeNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Clicking string-label active chip toggles active state", active)
        assertTrue(
            "String-label chip with active = true must be sunken (raised = false)",
            collectRoundedBevels(activeNode.fetchSemanticsNode()).any { !it.raised },
        )

        val precedenceNode = composeRule.onNodeWithTag("skeuo_string_chip_precedence")
        assertTrue(
            "String-label chip with checked = false and active = true must stay raised",
            collectRoundedBevels(precedenceNode.fetchSemanticsNode()).any { it.raised },
        )
    }

    @Test
    fun tabRowAndTabRenderRecessedContainerAndRaisedSunkenPressedTabsUnderSkeuomorph() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        var useLight by mutableStateOf(true)
        var selectedTab by mutableIntStateOf(0)
        var selectedScrollableTab by mutableIntStateOf(0)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = pack) {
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

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                pack = LayoutPacks.SKEUOMORPH
                useLight = light
            }
            composeRule.waitForIdle()
            for (tag in listOf("skeuo_tab_row", "skeuo_scrollable_tab_row")) {
                val rowBevels = collectRoundedBevels(composeRule.onNodeWithTag(tag).fetchSemanticsNode())
                assertTrue("$tag must render RoundedTactileBevelElement (light=$light)", rowBevels.isNotEmpty())
                assertTrue(
                    "$tag must render a flat zero-radius recessed bevel with bottom edge preserved (light=$light), got: $rowBevels",
                    rowBevels.all {
                        it.cornerRadius == 0.dp &&
                            it.bottomCornerRadius == 0.dp &&
                            !it.raised &&
                            !it.drawRim &&
                            !it.omitBottomEdgeWhenFlat
                    },
                )
            }
        }

        composeRule.runOnUiThread {
            pack = LayoutPacks.SKEUOMORPH
            useLight = true
        }
        composeRule.waitForIdle()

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

        for (retroPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            composeRule.runOnUiThread {
                pack = retroPack
                useLight = true
            }
            composeRule.waitForIdle()
            for (tag in listOf("skeuo_tab_row", "skeuo_scrollable_tab_row")) {
                val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
                val mods = node.layoutInfo.getModifierInfo().map { it.modifier }
                assertTrue(
                    "${retroPack.key} $tag must attach Bevel3DFrameElement",
                    mods.any { it is Bevel3DFrameElement },
                )
                assertTrue(
                    "${retroPack.key} $tag must install zero RoundedTactileBevelElement",
                    collectRoundedBevels(node).isEmpty(),
                )
            }
        }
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

    @Test
    fun filledTonalIconButtonForwardsActiveDrawBevelRimAndEnabledUnderSkeuomorph() {
        var active by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = LayoutPacks.SKEUOMORPH) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedFilledTonalIconButton(
                        onClick = { active = !active },
                        active = active,
                        modifier = Modifier.testTag("skeuo_tonal_default_rim"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Default rim")
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        drawBevelRim = false,
                        modifier = Modifier.testTag("skeuo_tonal_no_rim"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "No rim")
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        enabled = false,
                        drawBevelRim = false,
                        modifier = Modifier.testTag("skeuo_tonal_disabled"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Disabled")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val defaultNode = composeRule.onNodeWithTag("skeuo_tonal_default_rim")
        val defaultBevel = collectRoundedBevels(defaultNode.fetchSemanticsNode()).single()
        assertTrue("Default ThemedFilledTonalIconButton must keep drawRim = true", defaultBevel.drawRim)
        assertTrue("Inactive ThemedFilledTonalIconButton must be raised", defaultBevel.raised)
        assertTrue("Enabled ThemedFilledTonalIconButton must propagate enabled = true", defaultBevel.enabled)

        val _ = defaultNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Clicking toggles active state", active)
        val activeBevel = collectRoundedBevels(defaultNode.fetchSemanticsNode()).single()
        assertTrue("Default active ThemedFilledTonalIconButton must keep drawRim = true", activeBevel.drawRim)
        assertFalse("Active ThemedFilledTonalIconButton must depress (raised = false)", activeBevel.raised)

        val noRimBevel = collectRoundedBevels(composeRule.onNodeWithTag("skeuo_tonal_no_rim").fetchSemanticsNode()).single()
        assertFalse("drawBevelRim = false must suppress RoundedTactileBevelElement.drawRim", noRimBevel.drawRim)
        assertTrue("Inactive drawBevelRim = false button must remain raised", noRimBevel.raised)

        val disabledBevel = collectRoundedBevels(composeRule.onNodeWithTag("skeuo_tonal_disabled").fetchSemanticsNode()).single()
        assertFalse("Disabled drawBevelRim = false button must suppress drawRim", disabledBevel.drawRim)
        assertFalse("Disabled ThemedFilledTonalIconButton must propagate enabled = false", disabledBevel.enabled)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setVoiceStateForTest(
        voice: VoiceController,
        state: VoiceSessionState,
    ) {
        val field = VoiceController::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(voice) as MutableStateFlow<VoiceSessionState>).value = state
    }

    @Test
    fun topBarAudioAndVoiceButtonsUseSkeuomorphTactileBevelAndPreserveRetroAndFlatPacks() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val initialMuted = host.audioSettings.value.masterMuted
        val initialVoiceState = host.session.voice.state.value
        if (initialMuted) {
            host.toggleMasterMute()
        }
        setVoiceStateForTest(host.session.voice, VoiceSessionState.IDLE)

        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        var useLight by mutableStateOf(true)

        try {
            composeRule.setContent {
                val palette = if (useLight) lightPalette() else darkPalette()
                LinkpointTheme(palette = palette, layout = pack) {
                    Row {
                        HeaderActionIcons(
                            balance = "L$1,250",
                            host = host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                        )
                    }
                }
            }

            for (light in listOf(true, false)) {
                composeRule.runOnUiThread {
                    pack = LayoutPacks.SKEUOMORPH
                    useLight = light
                    if (host.audioSettings.value.masterMuted) {
                        host.toggleMasterMute()
                    }
                    setVoiceStateForTest(host.session.voice, VoiceSessionState.IDLE)
                }
                composeRule.waitForIdle()

                val soundTag = composeRule.onNodeWithTag("topbar_sound_button")

                val soundBounds = soundTag.getUnclippedBoundsInRoot()
                assertTrue("Sound button width ${soundBounds.width} must be >= 48.dp (light=$light)", soundBounds.width >= 47.5.dp)
                assertTrue("Sound button height ${soundBounds.height} must be >= 48.dp (light=$light)", soundBounds.height >= 47.5.dp)

                // Idle unified sound button: 1 RoundedTactileBevelElement (raised=true, drawRim=true), 0 Bevel3DFrameElement, 0 Border.
                val idleSoundModifiers = composeRule
                    .onNodeWithTag("topbar_sound_button", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .layoutInfo
                    .getModifierInfo()
                    .map { it.modifier }
                val idleSoundBevels = idleSoundModifiers.filterIsInstance<RoundedTactileBevelElement>()
                assertEquals("Skeuomorph topbar_sound_button must attach one RoundedTactileBevelElement (light=$light)", 1, idleSoundBevels.size)
                assertTrue("Skeuomorph topbar_sound_button must install zero Bevel3DFrameElements (light=$light)", idleSoundModifiers.none { it is Bevel3DFrameElement })
                assertTrue("Skeuomorph topbar_sound_button must not attach a flat Border modifier (light=$light)", idleSoundModifiers.none { it.javaClass.simpleName.contains("Border") })
                assertTrue("Idle topbar_sound_button must be raised (light=$light)", idleSoundBevels.single().raised)
                assertTrue("Skeuomorph topbar_sound_button must enable drawRim (light=$light)", idleSoundBevels.single().drawRim)
                assertNull("Idle Skeuomorph topbar_sound_button must use default calibrated rimColor (light=$light)", idleSoundBevels.single().rimColor)

                // Pressing idle sound button depresses bevel, cancelling restores raised.
                val _ = soundTag.performTouchInput { down(center) }
                composeRule.waitForIdle()
                val pressedSoundBevel = composeRule
                    .onNodeWithTag("topbar_sound_button", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .layoutInfo
                    .getModifierInfo()
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertFalse("Pressed topbar_sound_button must depress (light=$light)", pressedSoundBevel.raised)

                val _ = soundTag.performTouchInput { cancel() }
                composeRule.waitForIdle()
                val releasedSoundBevel = composeRule
                    .onNodeWithTag("topbar_sound_button", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .layoutInfo
                    .getModifierInfo()
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertTrue("Released idle topbar_sound_button must return to raised (light=$light)", releasedSoundBevel.raised)

                // Master mute renders sunken.
                composeRule.runOnUiThread { host.toggleMasterMute() }
                composeRule.waitForIdle()
                val mutedBevel = composeRule
                    .onNodeWithTag("topbar_sound_button", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .layoutInfo
                    .getModifierInfo()
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertFalse("Muted topbar_sound_button must remain sunken (light=$light)", mutedBevel.raised)
                assertNotNull("Muted topbar_sound_button must pass semantic rimColor (light=$light)", mutedBevel.rimColor)
                composeRule.runOnUiThread { host.toggleMasterMute() }
                composeRule.waitForIdle()

                // Live voice (CONNECTED) renders sunken.
                composeRule.runOnUiThread { setVoiceStateForTest(host.session.voice, VoiceSessionState.CONNECTED) }
                composeRule.waitForIdle()
                val liveVoiceBevel = composeRule
                    .onNodeWithTag("topbar_sound_button", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .layoutInfo
                    .getModifierInfo()
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertFalse("Live CONNECTED topbar_sound_button must render sunken (light=$light)", liveVoiceBevel.raised)
                assertNotNull("Live CONNECTED topbar_sound_button must pass semantic rimColor (light=$light)", liveVoiceBevel.rimColor)

                // VoiceSessionState.FAILED stays raised unless pressed.
                composeRule.runOnUiThread { setVoiceStateForTest(host.session.voice, VoiceSessionState.FAILED) }
                composeRule.waitForIdle()
                val failedVoiceBevel = composeRule
                    .onNodeWithTag("topbar_sound_button", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .layoutInfo
                    .getModifierInfo()
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertTrue("FAILED topbar_sound_button must stay raised when idle (light=$light)", failedVoiceBevel.raised)
                assertNotNull("FAILED topbar_sound_button must pass semantic rimColor (light=$light)", failedVoiceBevel.rimColor)

                val _ = soundTag.performTouchInput { down(center) }
                composeRule.waitForIdle()
                val pressedFailedVoiceBevel = composeRule
                    .onNodeWithTag("topbar_sound_button", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .layoutInfo
                    .getModifierInfo()
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertFalse("Pressed FAILED topbar_sound_button must depress (light=$light)", pressedFailedVoiceBevel.raised)
                val _ = soundTag.performTouchInput { cancel() }
                composeRule.waitForIdle()
            }

            // Retro pack (WIN95) preserves Bevel3DFrameElement and installs zero RoundedTactileBevelElement.
            composeRule.runOnUiThread {
                pack = LayoutPacks.WIN95
                useLight = true
                setVoiceStateForTest(host.session.voice, VoiceSessionState.IDLE)
            }
            composeRule.waitForIdle()
            val win95Mods = composeRule.onNodeWithTag("topbar_sound_button", useUnmergedTree = true).fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier }
            assertEquals("WIN95 topbar_sound_button must attach one Bevel3DFrameElement", 1, win95Mods.filterIsInstance<Bevel3DFrameElement>().size)
            assertTrue("WIN95 topbar_sound_button must install zero RoundedTactileBevelElements", win95Mods.none { it is RoundedTactileBevelElement })

            // Tonal pack (DEFAULT = M3_EXPRESSIVE) suppresses flat borders in normal contrast and installs zero bevel elements.
            composeRule.runOnUiThread { pack = LayoutPacks.DEFAULT }
            composeRule.waitForIdle()
            val defaultMods = composeRule.onNodeWithTag("topbar_sound_button", useUnmergedTree = true).fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier }
            assertTrue("DEFAULT topbar_sound_button must install zero RoundedTactileBevelElements", defaultMods.none { it is RoundedTactileBevelElement })
            assertTrue("DEFAULT topbar_sound_button must install zero Bevel3DFrameElements", defaultMods.none { it is Bevel3DFrameElement })
            assertTrue("DEFAULT (M3_EXPRESSIVE) topbar_sound_button must suppress flat Border modifier in normal contrast", defaultMods.none { it.javaClass.simpleName.contains("Border") })

            // Non-tonal pack (POLISHED) preserves flat border and installs zero bevel elements.
            composeRule.runOnUiThread { pack = LayoutPacks.POLISHED }
            composeRule.waitForIdle()
            val nonTonalMods = composeRule.onNodeWithTag("topbar_sound_button", useUnmergedTree = true).fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier }
            assertTrue("Non-tonal topbar_sound_button must install zero RoundedTactileBevelElements", nonTonalMods.none { it is RoundedTactileBevelElement })
            assertTrue("Non-tonal topbar_sound_button must install zero Bevel3DFrameElements", nonTonalMods.none { it is Bevel3DFrameElement })
            assertTrue("Non-tonal topbar_sound_button must keep a flat Border modifier", nonTonalMods.any { it.javaClass.simpleName.contains("Border") })
        } finally {
            setVoiceStateForTest(host.session.voice, initialVoiceState)
            if (host.audioSettings.value.masterMuted != initialMuted) {
                host.toggleMasterMute()
            }
        }
    }

    @Test
    fun clickableSurfaceAndClickableThemedSurfaceDepressOnPressAndDimWhenDisabledUnderSkeuomorph() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        var useLight by mutableStateOf(true)
        var surfaceClicks by mutableIntStateOf(0)
        var cardClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = pack) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedClickableSurface(
                        onClick = { cardClicks += 1 },
                        modifier = Modifier.testTag("skeuo_clickable_surface_enabled"),
                    ) {
                        Text(
                            text = "Clickable Card",
                            modifier = Modifier.testTag("skeuo_clickable_surface_enabled_label"),
                        )
                    }
                    ThemedClickableSurface(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.testTag("skeuo_clickable_surface_disabled"),
                    ) {
                        Text(
                            text = "Disabled Card",
                            modifier = Modifier.testTag("skeuo_clickable_surface_disabled_label"),
                        )
                    }
                    ThemedSurface(
                        onClick = { surfaceClicks += 1 },
                        modifier = Modifier.testTag("skeuo_themed_surface_clickable_enabled"),
                    ) {
                        Text(
                            text = "Clickable Surface",
                            modifier = Modifier.testTag("skeuo_themed_surface_clickable_enabled_label"),
                        )
                    }
                    ThemedSurface(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.testTag("skeuo_themed_surface_clickable_disabled"),
                    ) {
                        Text(
                            text = "Disabled Surface",
                            modifier = Modifier.testTag("skeuo_themed_surface_clickable_disabled_label"),
                        )
                    }
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                pack = LayoutPacks.SKEUOMORPH
                useLight = light
                cardClicks = 0
                surfaceClicks = 0
            }
            composeRule.waitForIdle()

            // ThemedClickableSurface: idle raised + enabled, press depressed, cancel restores raised, release triggers click and restores raised.
            val (idleCardRounded, idleCardSharp) = collectBevelElementsBetween(
                descendantTag = "skeuo_clickable_surface_enabled_label",
                ancestorTag = "skeuo_clickable_surface_enabled",
            )
            assertEquals("Idle ThemedClickableSurface must attach one RoundedTactileBevelElement (light=$light)", 1, idleCardRounded.size)
            assertTrue("Idle ThemedClickableSurface must be raised (light=$light)", idleCardRounded.single().raised)
            assertTrue("Enabled ThemedClickableSurface must have enabled = true (light=$light)", idleCardRounded.single().enabled)
            assertTrue("Skeuomorph ThemedClickableSurface must attach zero Bevel3DFrameElements (light=$light)", idleCardSharp.isEmpty())

            val cardNode = composeRule.onNodeWithTag("skeuo_clickable_surface_enabled")
            val _ = cardNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val (pressedCardRounded, _) = collectBevelElementsBetween(
                descendantTag = "skeuo_clickable_surface_enabled_label",
                ancestorTag = "skeuo_clickable_surface_enabled",
            )
            assertFalse("Pressed ThemedClickableSurface must depress (raised = false) (light=$light)", pressedCardRounded.single().raised)

            val _ = cardNode.performTouchInput { cancel() }
            composeRule.waitForIdle()
            val (cancelledCardRounded, _) = collectBevelElementsBetween(
                descendantTag = "skeuo_clickable_surface_enabled_label",
                ancestorTag = "skeuo_clickable_surface_enabled",
            )
            assertTrue("Cancelled ThemedClickableSurface must restore raised = true (light=$light)", cancelledCardRounded.single().raised)
            assertEquals("Cancelled touch must not fire click (light=$light)", 0, cardClicks)

            val _ = cardNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            assertFalse(
                "Re-pressed ThemedClickableSurface must depress (light=$light)",
                collectBevelElementsBetween(
                    "skeuo_clickable_surface_enabled_label",
                    "skeuo_clickable_surface_enabled",
                ).first.single().raised,
            )
            val _ = cardNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertEquals("Released touch must fire click (light=$light)", 1, cardClicks)
            assertTrue(
                "Released ThemedClickableSurface must restore raised = true (light=$light)",
                collectBevelElementsBetween(
                    "skeuo_clickable_surface_enabled_label",
                    "skeuo_clickable_surface_enabled",
                ).first.single().raised,
            )

            // Disabled ThemedClickableSurface keeps rounded bevel with enabled = false.
            val (disabledCardRounded, disabledCardSharp) = collectBevelElementsBetween(
                descendantTag = "skeuo_clickable_surface_disabled_label",
                ancestorTag = "skeuo_clickable_surface_disabled",
            )
            assertEquals("Disabled ThemedClickableSurface must attach one RoundedTactileBevelElement (light=$light)", 1, disabledCardRounded.size)
            assertFalse("Disabled ThemedClickableSurface must forward enabled = false (light=$light)", disabledCardRounded.single().enabled)
            assertTrue("Disabled ThemedClickableSurface must stay raised (light=$light)", disabledCardRounded.single().raised)
            assertTrue("Disabled Skeuomorph ThemedClickableSurface must attach zero Bevel3DFrameElements (light=$light)", disabledCardSharp.isEmpty())

            // Clickable ThemedSurface overload delegates press depression and disabled dimming.
            val (idleSurfaceRounded, _) = collectBevelElementsBetween(
                descendantTag = "skeuo_themed_surface_clickable_enabled_label",
                ancestorTag = "skeuo_themed_surface_clickable_enabled",
            )
            assertTrue("Idle clickable ThemedSurface must be raised (light=$light)", idleSurfaceRounded.single().raised)
            assertTrue("Enabled clickable ThemedSurface must have enabled = true (light=$light)", idleSurfaceRounded.single().enabled)

            val surfaceNode = composeRule.onNodeWithTag("skeuo_themed_surface_clickable_enabled")
            val _ = surfaceNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            assertFalse(
                "Pressed clickable ThemedSurface must depress (light=$light)",
                collectBevelElementsBetween(
                    "skeuo_themed_surface_clickable_enabled_label",
                    "skeuo_themed_surface_clickable_enabled",
                ).first.single().raised,
            )
            val _ = surfaceNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertEquals("Released clickable ThemedSurface must fire click (light=$light)", 1, surfaceClicks)
            assertTrue(
                "Released clickable ThemedSurface must restore raised = true (light=$light)",
                collectBevelElementsBetween(
                    "skeuo_themed_surface_clickable_enabled_label",
                    "skeuo_themed_surface_clickable_enabled",
                ).first.single().raised,
            )

            val (disabledSurfaceRounded, _) = collectBevelElementsBetween(
                descendantTag = "skeuo_themed_surface_clickable_disabled_label",
                ancestorTag = "skeuo_themed_surface_clickable_disabled",
            )
            assertEquals("Disabled clickable ThemedSurface must attach one RoundedTactileBevelElement (light=$light)", 1, disabledSurfaceRounded.size)
            assertFalse("Disabled clickable ThemedSurface must forward enabled = false (light=$light)", disabledSurfaceRounded.single().enabled)
        }

        // WIN95 and WINAMP preserve Bevel3DFrameElement and attach zero RoundedTactileBevelElements.
        for (retroPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            composeRule.runOnUiThread {
                pack = retroPack
                useLight = true
            }
            composeRule.waitForIdle()
            for ((ancestor, descendant) in listOf(
                "skeuo_clickable_surface_enabled" to "skeuo_clickable_surface_enabled_label",
                "skeuo_clickable_surface_disabled" to "skeuo_clickable_surface_disabled_label",
                "skeuo_themed_surface_clickable_enabled" to "skeuo_themed_surface_clickable_enabled_label",
            )) {
                val (rounded, sharp) = collectBevelElementsBetween(descendant, ancestor)
                assertTrue("${retroPack.key} $ancestor must attach zero RoundedTactileBevelElements", rounded.isEmpty())
                assertTrue("${retroPack.key} $ancestor must preserve Bevel3DFrameElement", sharp.isNotEmpty())
            }
        }

        // DEFAULT pack attaches zero bevel elements.
        composeRule.runOnUiThread { pack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()
        for ((ancestor, descendant) in listOf(
            "skeuo_clickable_surface_enabled" to "skeuo_clickable_surface_enabled_label",
            "skeuo_clickable_surface_disabled" to "skeuo_clickable_surface_disabled_label",
            "skeuo_themed_surface_clickable_enabled" to "skeuo_themed_surface_clickable_enabled_label",
        )) {
            val (rounded, sharp) = collectBevelElementsBetween(descendant, ancestor)
            assertTrue("DEFAULT $ancestor must attach zero RoundedTactileBevelElements", rounded.isEmpty())
            assertTrue("DEFAULT $ancestor must attach zero Bevel3DFrameElements", sharp.isEmpty())
        }
    }

    @Test
    fun disabledSkeuomorphButtonChipTabAndIconButtonForwardDisabledBevelAndPreserveRetroAndFlatPacks() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        var useLight by mutableStateOf(true)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = pack) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.PRIMARY,
                            enabled = false,
                            modifier = Modifier.testTag("disabled_primary_button"),
                        ) {
                            Text("Primary")
                        }
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.TONAL,
                            enabled = false,
                            modifier = Modifier.testTag("disabled_tonal_button"),
                        ) {
                            Text("Tonal")
                        }
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.OUTLINED,
                            enabled = false,
                            modifier = Modifier.testTag("disabled_outlined_button"),
                        ) {
                            Text("Outlined")
                        }
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.TEXT,
                            enabled = false,
                            modifier = Modifier.testTag("disabled_text_button"),
                        ) {
                            Text("Text")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemedChip(
                            onClick = {},
                            label = { Text("Disabled Chip") },
                            selected = false,
                            enabled = false,
                            modifier = Modifier.testTag("disabled_chip"),
                        )
                        ThemedIconButton(
                            onClick = {},
                            enabled = false,
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            ),
                            modifier = Modifier.testTag("disabled_icon_button"),
                        ) {
                            Icon(Icons.Filled.Menu, contentDescription = "Disabled Menu")
                        }
                    }
                    ThemedTabRow(
                        selectedTabIndex = 0,
                        modifier = Modifier.testTag("disabled_tab_row"),
                    ) {
                        ThemedTab(
                            selected = true,
                            onClick = {},
                            text = { Text("Active") },
                            modifier = Modifier.testTag("enabled_tab"),
                        )
                        ThemedTab(
                            selected = false,
                            onClick = {},
                            enabled = false,
                            text = { Text("Disabled Tab") },
                            modifier = Modifier.testTag("disabled_tab"),
                        )
                    }
                }
            }
        }

        val disabledBeveledTags = listOf(
            "disabled_primary_button",
            "disabled_tonal_button",
            "disabled_outlined_button",
            "disabled_chip",
            "disabled_icon_button",
            "disabled_tab",
        )

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                pack = LayoutPacks.SKEUOMORPH
                useLight = light
            }
            composeRule.waitForIdle()

            for (tag in disabledBeveledTags) {
                val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
                val rounded = collectRoundedBevels(node)
                val sharp = collectSharpBevels(node)
                assertEquals(
                    "Disabled Skeuomorph $tag must attach one RoundedTactileBevelElement (light=$light)",
                    1,
                    rounded.size,
                )
                assertFalse(
                    "Disabled Skeuomorph $tag must forward enabled = false (light=$light)",
                    rounded.single().enabled,
                )
                assertTrue(
                    "Disabled Skeuomorph $tag must attach zero Bevel3DFrameElements (light=$light)",
                    sharp.isEmpty(),
                )
            }

            // Disabled TEXT button must remain un-beveled.
            val textButtonNode = composeRule.onNodeWithTag("disabled_text_button").fetchSemanticsNode()
            assertTrue(
                "Disabled Skeuomorph TEXT button must attach zero RoundedTactileBevelElements (light=$light)",
                collectRoundedBevels(textButtonNode).isEmpty(),
            )
        }

        // WIN95 and WINAMP preserve Bevel3DFrameElement and attach zero RoundedTactileBevelElements.
        for (retroPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            composeRule.runOnUiThread {
                pack = retroPack
                useLight = true
            }
            composeRule.waitForIdle()
            for (tag in disabledBeveledTags) {
                val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
                assertTrue(
                    "${retroPack.key} $tag must attach zero RoundedTactileBevelElements",
                    collectRoundedBevels(node).isEmpty(),
                )
                assertTrue(
                    "${retroPack.key} $tag must preserve Bevel3DFrameElement",
                    collectSharpBevels(node).isNotEmpty(),
                )
            }
        }

        // DEFAULT pack attaches zero bevel elements.
        composeRule.runOnUiThread { pack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()
        for (tag in disabledBeveledTags + "disabled_text_button") {
            val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            assertTrue("DEFAULT $tag must attach zero RoundedTactileBevelElements", collectRoundedBevels(node).isEmpty())
            assertTrue("DEFAULT $tag must attach zero Bevel3DFrameElements", collectSharpBevels(node).isEmpty())
        }
    }

    private fun collectBevelElementsBetweenLayouts(
        descendantLayout: LayoutInfo,
        ancestorLayout: LayoutInfo,
    ): Pair<List<RoundedTactileBevelElement>, List<Bevel3DFrameElement>> {
        val rounded = mutableListOf<RoundedTactileBevelElement>()
        val sharp = mutableListOf<Bevel3DFrameElement>()
        var current: LayoutInfo? = descendantLayout
        while (current != null) {
            current.getModifierInfo().forEach { info ->
                info.modifier.foldIn(Unit) { _, element ->
                    when (element) {
                        is RoundedTactileBevelElement -> rounded += element
                        is Bevel3DFrameElement -> sharp += element
                    }
                }
            }
            if (current == ancestorLayout) break
            current = current.parentInfo
        }
        return rounded to sharp
    }

    @Test
    fun disabledSkeuomorphSurfaceSegmentCaptionTaskbarAndTextFieldForwardDisabledBevelAndPreserveRetroAndFlatPacks() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        var useLight by mutableStateOf(true)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = pack) {
                val look = LocalLinkpointLook.current
                val floaterChrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedSurface(
                        enabled = false,
                        modifier = Modifier.testTag("disabled_static_surface"),
                    ) {
                        Text(
                            text = "Disabled Surface",
                            modifier = Modifier.testTag("disabled_static_surface_label"),
                        )
                    }
                    ThemedSegmentedSelector(
                        options = listOf(
                            ThemedSegmentedOption(
                                value = "active",
                                label = "Active",
                                enabled = true,
                                testTag = "enabled_segment_item",
                            ),
                            ThemedSegmentedOption(
                                value = "disabled",
                                label = "Disabled",
                                enabled = false,
                                testTag = "disabled_segment_item",
                            ),
                        ),
                        selectedValue = "active",
                        onSelect = {},
                        role = Role.RadioButton,
                        fillMaxWidth = true,
                        scrollable = false,
                    )
                    FloaterCaptionButton(
                        chrome = floaterChrome,
                        icon = Icons.Filled.Menu,
                        contentDescription = "Disabled Floater Caption",
                        onClick = {},
                        enabled = false,
                        chromeTestTag = "disabled_caption_chrome",
                    )
                    DesktopTaskbarToggleButton(
                        accessibleLabel = "Disabled Taskbar Toggle",
                        active = false,
                        enabled = false,
                        onClick = {},
                        modifier = Modifier.testTag("disabled_taskbar_toggle"),
                    ) {
                        Text(
                            text = "OFF",
                            modifier = Modifier.testTag("disabled_taskbar_toggle_label"),
                        )
                    }
                    ThemedTextField(
                        value = "Locked",
                        onValueChange = {},
                        enabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("disabled_text_field"),
                    )
                }
            }
        }

        fun captionBevels(): Pair<List<RoundedTactileBevelElement>, List<Bevel3DFrameElement>> {
            val ancestor = composeRule
                .onNodeWithTag("disabled_caption_chrome", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
            val descendant = composeRule
                .onNodeWithContentDescription("Disabled Floater Caption", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
            return collectBevelElementsBetweenLayouts(descendant, ancestor)
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                pack = LayoutPacks.SKEUOMORPH
                useLight = light
            }
            composeRule.waitForIdle()

            // Non-clickable ThemedSurface
            val (surfaceRounded, surfaceSharp) = collectBevelElementsBetween(
                descendantTag = "disabled_static_surface_label",
                ancestorTag = "disabled_static_surface",
            )
            assertEquals("Disabled non-clickable ThemedSurface must attach one RoundedTactileBevelElement (light=$light)", 1, surfaceRounded.size)
            assertFalse("Disabled non-clickable ThemedSurface must forward enabled = false (light=$light)", surfaceRounded.single().enabled)
            assertTrue("Disabled non-clickable ThemedSurface must attach zero Bevel3DFrameElements (light=$light)", surfaceSharp.isEmpty())

            // ThemedSegmentedSelector items
            val enabledSegBevels = collectRoundedBevels(composeRule.onNodeWithTag("enabled_segment_item").fetchSemanticsNode())
            assertEquals("Enabled ThemedSegmentedSelector item must attach one RoundedTactileBevelElement (light=$light)", 1, enabledSegBevels.size)
            assertTrue("Enabled ThemedSegmentedSelector item must keep enabled = true (light=$light)", enabledSegBevels.single().enabled)

            val disabledSegNode = composeRule.onNodeWithTag("disabled_segment_item").fetchSemanticsNode()
            val disabledSegBevels = collectRoundedBevels(disabledSegNode)
            assertEquals("Disabled ThemedSegmentedSelector item must attach one RoundedTactileBevelElement (light=$light)", 1, disabledSegBevels.size)
            assertFalse("Disabled ThemedSegmentedSelector item must forward enabled = false (light=$light)", disabledSegBevels.single().enabled)
            assertTrue("Disabled ThemedSegmentedSelector item must attach zero Bevel3DFrameElements (light=$light)", collectSharpBevels(disabledSegNode).isEmpty())

            // FloaterCaptionButton
            val (captionRounded, captionSharp) = captionBevels()
            assertEquals("Disabled FloaterCaptionButton must attach one RoundedTactileBevelElement (light=$light)", 1, captionRounded.size)
            assertFalse("Disabled FloaterCaptionButton must forward enabled = false (light=$light)", captionRounded.single().enabled)
            assertTrue("Disabled FloaterCaptionButton must attach zero Bevel3DFrameElements (light=$light)", captionSharp.isEmpty())

            // DesktopTaskbarToggleButton
            val (taskbarRounded, taskbarSharp) = collectBevelElementsBetween(
                descendantTag = "disabled_taskbar_toggle_label",
                ancestorTag = "disabled_taskbar_toggle",
            )
            assertEquals("Disabled DesktopTaskbarToggleButton must attach one RoundedTactileBevelElement (light=$light)", 1, taskbarRounded.size)
            assertFalse("Disabled DesktopTaskbarToggleButton must forward enabled = false (light=$light)", taskbarRounded.single().enabled)
            assertTrue("Disabled DesktopTaskbarToggleButton must attach zero Bevel3DFrameElements (light=$light)", taskbarSharp.isEmpty())

            // ThemedTextField
            val fieldNode = composeRule.onNodeWithTag("disabled_text_field").fetchSemanticsNode()
            val fieldRounded = collectRoundedBevels(fieldNode)
            assertEquals("Disabled ThemedTextField must attach one RoundedTactileBevelElement (light=$light)", 1, fieldRounded.size)
            assertFalse("Disabled ThemedTextField must forward enabled = false (light=$light)", fieldRounded.single().enabled)
            assertFalse("Disabled ThemedTextField must stay recessed (raised = false) (light=$light)", fieldRounded.single().raised)
            assertTrue("Disabled ThemedTextField must attach zero Bevel3DFrameElements (light=$light)", collectSharpBevels(fieldNode).isEmpty())
        }

        // WIN95 and WINAMP attach zero RoundedTactileBevelElements and preserve sharp bevels on surface/taskbar/caption.
        for (retroPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            composeRule.runOnUiThread {
                pack = retroPack
                useLight = true
            }
            composeRule.waitForIdle()

            val (surfaceRounded, surfaceSharp) = collectBevelElementsBetween("disabled_static_surface_label", "disabled_static_surface")
            assertTrue("${retroPack.key} disabled ThemedSurface must attach zero RoundedTactileBevelElements", surfaceRounded.isEmpty())
            assertTrue("${retroPack.key} disabled ThemedSurface must preserve Bevel3DFrameElement", surfaceSharp.isNotEmpty())

            val (taskbarRounded, taskbarSharp) = collectBevelElementsBetween("disabled_taskbar_toggle_label", "disabled_taskbar_toggle")
            assertTrue("${retroPack.key} disabled DesktopTaskbarToggleButton must attach zero RoundedTactileBevelElements", taskbarRounded.isEmpty())
            assertTrue("${retroPack.key} disabled DesktopTaskbarToggleButton must preserve Bevel3DFrameElement", taskbarSharp.isNotEmpty())

            val (captionRounded, _) = captionBevels()
            assertTrue("${retroPack.key} disabled FloaterCaptionButton must attach zero RoundedTactileBevelElements", captionRounded.isEmpty())

            val segNode = composeRule.onNodeWithTag("disabled_segment_item").fetchSemanticsNode()
            assertTrue("${retroPack.key} disabled ThemedSegmentedSelector item must attach zero RoundedTactileBevelElements", collectRoundedBevels(segNode).isEmpty())

            val fieldNode = composeRule.onNodeWithTag("disabled_text_field").fetchSemanticsNode()
            assertTrue("${retroPack.key} disabled ThemedTextField must attach zero RoundedTactileBevelElements", collectRoundedBevels(fieldNode).isEmpty())
        }

        // DEFAULT pack attaches zero bevel elements across all five controls.
        composeRule.runOnUiThread { pack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val (defaultSurfaceRounded, defaultSurfaceSharp) = collectBevelElementsBetween("disabled_static_surface_label", "disabled_static_surface")
        assertTrue("DEFAULT disabled ThemedSurface must attach zero RoundedTactileBevelElements", defaultSurfaceRounded.isEmpty())
        assertTrue("DEFAULT disabled ThemedSurface must attach zero Bevel3DFrameElements", defaultSurfaceSharp.isEmpty())

        val (defaultTaskbarRounded, defaultTaskbarSharp) = collectBevelElementsBetween("disabled_taskbar_toggle_label", "disabled_taskbar_toggle")
        assertTrue("DEFAULT disabled DesktopTaskbarToggleButton must attach zero RoundedTactileBevelElements", defaultTaskbarRounded.isEmpty())
        assertTrue("DEFAULT disabled DesktopTaskbarToggleButton must attach zero Bevel3DFrameElements", defaultTaskbarSharp.isEmpty())

        val (defaultCaptionRounded, defaultCaptionSharp) = captionBevels()
        assertTrue("DEFAULT disabled FloaterCaptionButton must attach zero RoundedTactileBevelElements", defaultCaptionRounded.isEmpty())
        assertTrue("DEFAULT disabled FloaterCaptionButton must attach zero Bevel3DFrameElements", defaultCaptionSharp.isEmpty())

        for (tag in listOf("enabled_segment_item", "disabled_segment_item", "disabled_text_field")) {
            val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            assertTrue("DEFAULT $tag must attach zero RoundedTactileBevelElements", collectRoundedBevels(node).isEmpty())
            assertTrue("DEFAULT $tag must attach zero Bevel3DFrameElements", collectSharpBevels(node).isEmpty())
        }
    }

    @Test
    fun desktopChromeAndFloaterInteractiveBorderContractExcludesBevelPacksAndCustomFrames() {
        for (palette in listOf(lightPalette(), darkPalette())) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                val isSharpBevel = LookResolver.isSharpBevel(pack)
                val isRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !isSharpBevel
                val expectedDrawBorder = !isSharpBevel && !isRoundedBevel

                assertEquals(
                    "Desktop chrome drawBorder mismatch for pack=${pack.key} light=${palette.light}",
                    expectedDrawBorder,
                    shouldDrawDesktopChromeInteractiveBorder(
                        look = look,
                        isSharpBevel = isSharpBevel,
                        hasCustomFrameModifier = false,
                    ),
                )
                assertFalse(
                    "Desktop chrome drawBorder must stay false with custom frame modifier for pack=${pack.key}",
                    shouldDrawDesktopChromeInteractiveBorder(
                        look = look,
                        isSharpBevel = isSharpBevel,
                        hasCustomFrameModifier = true,
                    ),
                )
                assertEquals(
                    "Floater drag drawBorder mismatch for pack=${pack.key} light=${palette.light}",
                    expectedDrawBorder,
                    shouldDrawFloaterInteractiveDragBorder(
                        isSharpBevel = isSharpBevel,
                        isRoundedBevel = isRoundedBevel,
                    ),
                )
            }
        }

        // Explicitly verify key representative packs.
        for (bevelPack in listOf(LayoutPacks.SKEUOMORPH, LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            val cs = buildLinkpointColorScheme(lightPalette(), bevelPack)
            val extra = buildLinkpointExtraColors(lightPalette(), bevelPack)
            val look = LookResolver.resolve(bevelPack, cs, extra)
            val isSharp = LookResolver.isSharpBevel(bevelPack)
            val isRounded = look.surfaceTreatment == SurfaceTreatment.BEVEL && !isSharp
            assertFalse(
                "${bevelPack.key} must suppress desktop chrome interactive border",
                shouldDrawDesktopChromeInteractiveBorder(
                    look = look,
                    isSharpBevel = isSharp,
                    hasCustomFrameModifier = false,
                ),
            )
            assertFalse(
                "${bevelPack.key} must suppress floater drag interactive border",
                shouldDrawFloaterInteractiveDragBorder(
                    isSharpBevel = isSharp,
                    isRoundedBevel = isRounded,
                ),
            )
        }

        val defaultCs = buildLinkpointColorScheme(lightPalette(), LayoutPacks.DEFAULT)
        val defaultExtra = buildLinkpointExtraColors(lightPalette(), LayoutPacks.DEFAULT)
        val defaultLook = LookResolver.resolve(LayoutPacks.DEFAULT, defaultCs, defaultExtra)
        assertTrue(
            "DEFAULT pack must keep desktop chrome interactive border",
            shouldDrawDesktopChromeInteractiveBorder(
                look = defaultLook,
                isSharpBevel = false,
                hasCustomFrameModifier = false,
            ),
        )
        assertTrue(
            "DEFAULT pack must keep floater drag interactive border",
            shouldDrawFloaterInteractiveDragBorder(
                isSharpBevel = false,
                isRoundedBevel = false,
            ),
        )
    }

    @Test
    fun desktopChromeControlsPreserveSkeuomorphRoundedBevelAndRetroSharpBevelContracts() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        var useLight by mutableStateOf(true)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = pack) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopMenuBarTrigger(
                        label = "World",
                        expanded = false,
                        onClick = {},
                        modifier = Modifier.testTag("bevel_menu_trigger"),
                    )
                    DesktopTaskbarWindowPill(
                        title = "Chat",
                        isFocused = false,
                        isMinimized = false,
                        onClick = {},
                        modifier = Modifier.testTag("bevel_window_pill"),
                    )
                    DesktopTaskbarToggleButton(
                        accessibleLabel = "Camera",
                        active = false,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier.testTag("bevel_toggle_btn"),
                    ) {
                        Text(
                            text = "CAM",
                            modifier = Modifier.testTag("bevel_toggle_btn_label"),
                        )
                    }
                }
            }
        }

        val controlTags = listOf("bevel_menu_trigger", "bevel_window_pill", "bevel_toggle_btn")

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                pack = LayoutPacks.SKEUOMORPH
                useLight = light
            }
            composeRule.waitForIdle()

            for (tag in controlTags) {
                val node = composeRule.onNodeWithTag(tag)
                val idleRounded = collectRoundedBevels(node.fetchSemanticsNode())
                assertTrue("SKEUOMORPH $tag must attach raised RoundedTactileBevelElement (light=$light)", idleRounded.any { it.raised })
                assertTrue("SKEUOMORPH $tag must attach zero Bevel3DFrameElements (light=$light)", collectSharpBevels(node.fetchSemanticsNode()).isEmpty())

                val _ = node.performTouchInput { down(center) }
                composeRule.waitForIdle()
                val pressedRounded = collectRoundedBevels(node.fetchSemanticsNode())
                assertTrue("SKEUOMORPH $tag must depress bevel while pressed (light=$light)", pressedRounded.any { !it.raised })

                val _ = node.performTouchInput { cancel() }
                composeRule.waitForIdle()
            }
        }

        for (retroPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            composeRule.runOnUiThread {
                pack = retroPack
                useLight = true
            }
            composeRule.waitForIdle()

            for (tag in controlTags) {
                val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
                assertTrue("${retroPack.key} $tag must attach zero RoundedTactileBevelElements", collectRoundedBevels(node).isEmpty())
                assertTrue("${retroPack.key} $tag must preserve Bevel3DFrameElement", collectSharpBevels(node).isNotEmpty())
            }
        }

        composeRule.runOnUiThread { pack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()
        for (tag in controlTags) {
            val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            assertTrue("DEFAULT $tag must attach zero RoundedTactileBevelElements", collectRoundedBevels(node).isEmpty())
            assertTrue("DEFAULT $tag must attach zero Bevel3DFrameElements", collectSharpBevels(node).isEmpty())
        }
    }

    @Test
    fun skeuomorphRecessedLightingSuppressesInHighContrastAndAttenuatesWhenDisabled() {
        for (palette in listOf(lightPalette(), darkPalette())) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)

            val enabledLighting = resolveSkeuomorphRecessedLighting(
                isLight = extra.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = extra.specularHighlight,
                highContrast = false,
                enabled = true,
            )
            val disabledLighting = resolveSkeuomorphRecessedLighting(
                isLight = extra.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = extra.specularHighlight,
                highContrast = false,
                enabled = false,
            )
            val highContrastLighting = resolveSkeuomorphRecessedLighting(
                isLight = extra.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = extra.specularHighlight,
                highContrast = true,
                enabled = true,
            )

            assertEquals(
                "High contrast topShadowColor must be Color.Transparent (${palette.key})",
                Color.Transparent,
                highContrastLighting.topShadowColor,
            )
            assertEquals(
                "High contrast bottomCatchlightColor must be Color.Transparent (${palette.key})",
                Color.Transparent,
                highContrastLighting.bottomCatchlightColor,
            )
            assertEquals(
                "Disabled topShadowColor alpha must scale by 0.38f (${palette.key})",
                enabledLighting.topShadowColor.alpha * 0.38f,
                disabledLighting.topShadowColor.alpha,
                0.005f,
            )
            assertEquals(
                "Disabled bottomCatchlightColor alpha must scale by 0.38f (${palette.key})",
                enabledLighting.bottomCatchlightColor.alpha * 0.38f,
                disabledLighting.bottomCatchlightColor.alpha,
                0.005f,
            )
        }
    }

    @Test
    fun skeuomorphControlsTracksAndIconButtonsEnforceHighContrastPolicy() {
        var useLight by mutableStateOf(true)
        var activePack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        var highContrast by mutableStateOf(true)
        var sliderValue by mutableFloatStateOf(0.5f)
        var textValue by mutableStateOf("High contrast")

        fun hasNonZeroShadow(modifiers: List<ModifierInfo>): Boolean = modifiers.any { info ->
            val text = info.modifier.toString()
            val name = info.modifier::class.java.simpleName
            if (name.contains("Shadow", ignoreCase = true)) {
                !text.contains("elevation=0.0.dp")
            } else {
                val match = Regex("""shadowElevation=([0-9]+(?:\.[0-9]+)?)""").find(text)
                (match?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 0f) > 0f
            }
        }

        fun hasGradientBrush(modifiers: List<ModifierInfo>): Boolean = modifiers.any { info ->
            val text = info.modifier.toString()
            text.contains("LinearGradient", ignoreCase = true) ||
                text.contains("VerticalGradient", ignoreCase = true) ||
                (text.contains("Brush", ignoreCase = true) && text.contains("Gradient", ignoreCase = true))
        }

        fun maxBorderWidthDp(modifiers: List<ModifierInfo>): Float = modifiers.mapNotNull { info ->
            val text = info.modifier.toString()
            if (text.contains("Border", ignoreCase = true)) {
                Regex("""width=([0-9]+(?:\.[0-9]+)?)\.dp""").find(text)?.groupValues?.getOrNull(1)?.toFloatOrNull()
            } else {
                null
            }
        }.maxOrNull() ?: 0f

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = activePack, highContrastOverride = highContrast) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SkinSwitchIndicator(checked = true, enabled = true)
                        SkinCheckboxIndicator(checked = true, enabled = true)
                        SkinRadioIndicator(selected = true, enabled = true)
                        ThemedIconButton(
                            onClick = {},
                            checked = true,
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            ),
                            modifier = Modifier.testTag("hc_bordered_icon_btn"),
                        ) {
                            Icon(Icons.Filled.Menu, contentDescription = "Menu")
                        }
                    }
                    SkinSlider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        modifier = Modifier.testTag("hc_slider"),
                    )
                    ThemedTextField(
                        value = textValue,
                        onValueChange = { textValue = it },
                        modifier = Modifier.testTag("hc_text_field"),
                    )
                    ThemedLinearTrack(
                        progress = 0.6f,
                        height = 10.dp,
                        contentDescription = "HC Progress",
                        modifier = Modifier.testTag("hc_linear_track"),
                    )
                    ThemedStackedTrack(
                        segments = listOf(
                            TrackSegment(0.4f, MaterialTheme.colorScheme.primary),
                            TrackSegment(0.3f, MaterialTheme.colorScheme.secondary),
                        ),
                        height = 14.dp,
                        modifier = Modifier.testTag("hc_stacked_track"),
                    )
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                activePack = LayoutPacks.SKEUOMORPH
                useLight = light
                highContrast = true
            }
            composeRule.waitForIdle()

            val switchTrackMods = composeRule.onNodeWithTag("skin_switch_skeuomorph", useUnmergedTree = true)
                .fetchSemanticsNode().layoutInfo.getModifierInfo()
            val switchThumbMods = composeRule.onNodeWithTag("skin_switch_skeuomorph_thumb", useUnmergedTree = true)
                .fetchSemanticsNode().layoutInfo.getModifierInfo()
            val checkboxMods = composeRule.onNodeWithTag("skin_checkbox_skeuomorph", useUnmergedTree = true)
                .fetchSemanticsNode().layoutInfo.getModifierInfo()
            val radioMods = composeRule.onNodeWithTag("skin_radio_skeuomorph", useUnmergedTree = true)
                .fetchSemanticsNode().layoutInfo.getModifierInfo()
            val sliderThumbMods = composeRule.onNodeWithTag("skin_slider_thumb_skeuomorph", useUnmergedTree = true)
                .fetchSemanticsNode().layoutInfo.getModifierInfo()
            val linearTrackMods = composeRule.onNodeWithTag("hc_linear_track", useUnmergedTree = true)
                .fetchSemanticsNode().layoutInfo.getModifierInfo()
            val stackedTrackMods = composeRule.onNodeWithTag("hc_stacked_track", useUnmergedTree = true)
                .fetchSemanticsNode().layoutInfo.getModifierInfo()
            val iconBtnMods = composeRule.onNodeWithTag("hc_bordered_icon_btn", useUnmergedTree = true)
                .fetchSemanticsNode().layoutInfo.getModifierInfo()

            assertFalse("Switch thumb must suppress drop shadow in HC (light=$light)", hasNonZeroShadow(switchThumbMods))
            assertFalse("Slider knob must suppress drop shadow in HC (light=$light)", hasNonZeroShadow(sliderThumbMods))

            assertFalse("Switch track must suppress recessed gradient in HC (light=$light)", hasGradientBrush(switchTrackMods))
            assertFalse("Switch thumb must suppress gradient in HC (light=$light)", hasGradientBrush(switchThumbMods))
            assertFalse("Checkbox must suppress recessed gradient in HC (light=$light)", hasGradientBrush(checkboxMods))
            assertFalse("Radio must suppress recessed gradient in HC (light=$light)", hasGradientBrush(radioMods))
            assertTrue(
                "Radio must suppress CircularSunkenBevelElement in Skeuomorph HC (light=$light)",
                radioMods.none { it.modifier::class.java.simpleName == "CircularSunkenBevelElement" },
            )
            assertFalse("Slider knob must suppress gradient in HC (light=$light)", hasGradientBrush(sliderThumbMods))
            assertFalse("Linear track must suppress recessed gradient in HC (light=$light)", hasGradientBrush(linearTrackMods))
            assertFalse("Stacked track must suppress recessed gradient in HC (light=$light)", hasGradientBrush(stackedTrackMods))

            assertTrue("Switch track border must be >= 2.dp in HC (light=$light)", maxBorderWidthDp(switchTrackMods) >= 2f)
            assertTrue("Switch thumb border must be >= 2.dp in HC (light=$light)", maxBorderWidthDp(switchThumbMods) >= 2f)
            assertTrue("Checkbox border must be >= 2.dp in HC (light=$light)", maxBorderWidthDp(checkboxMods) >= 2f)
            assertTrue("Radio border must be >= 2.dp in HC (light=$light)", maxBorderWidthDp(radioMods) >= 2f)
            assertTrue("Slider knob border must be >= 2.dp in HC (light=$light)", maxBorderWidthDp(sliderThumbMods) >= 2f)
            assertTrue("Linear track border must be >= 2.dp in HC (light=$light)", maxBorderWidthDp(linearTrackMods) >= 2f)
            assertTrue("Stacked track border must be >= 2.dp in HC (light=$light)", maxBorderWidthDp(stackedTrackMods) >= 2f)
            assertTrue("Bordered icon button border must be >= 2.dp in HC (light=$light)", maxBorderWidthDp(iconBtnMods) >= 2f)

            val _ = composeRule.onNodeWithTag("hc_text_field").assertIsDisplayed()
        }

        // Preserve WIN95 circular sunken bevel in high contrast
        composeRule.runOnUiThread {
            activePack = LayoutPacks.WIN95
            useLight = true
            highContrast = true
        }
        composeRule.waitForIdle()
        val win95RadioMods = composeRule.onNodeWithTag("skin_radio_win95", useUnmergedTree = true)
            .fetchSemanticsNode().layoutInfo.getModifierInfo()
        assertTrue(
            "WIN95_INSET radio must preserve CircularSunkenBevelElement in HC",
            win95RadioMods.any { it.modifier::class.java.simpleName == "CircularSunkenBevelElement" },
        )
    }

    @Test
    fun themedButtonPropagatesResolvedShapeRadiiToRoundedTactileBevelUnderSkeuomorph() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        val asymmetricShape = RoundedCornerShape(
            topStart = 16.dp,
            topEnd = 6.dp,
            bottomEnd = 12.dp,
            bottomStart = 4.dp,
        )
        val customGenericShape = GenericShape { size, _ ->
            moveTo(0f, 0f)
            lineTo(size.width, 0f)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = pack) {
                val look = LocalLinkpointLook.current
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedButton(
                        onClick = {},
                        modifier = Modifier.testTag("bevel_btn_default"),
                    ) {
                        Text("Default")
                    }
                    ThemedButton(
                        onClick = {},
                        shape = CircleShape,
                        modifier = Modifier.testTag("bevel_btn_circle"),
                    ) {
                        Text("Circle")
                    }
                    ThemedButton(
                        onClick = {},
                        shape = look.chipShape,
                        modifier = Modifier.testTag("bevel_btn_chip"),
                    ) {
                        Text("Chip")
                    }
                    ThemedButton(
                        onClick = {},
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.testTag("bevel_btn_large"),
                    ) {
                        Text("Large")
                    }
                    ThemedButton(
                        onClick = {},
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.testTag("bevel_btn_medium"),
                    ) {
                        Text("Medium")
                    }
                    ThemedButton(
                        onClick = {},
                        shape = RectangleShape,
                        modifier = Modifier.testTag("bevel_btn_rect"),
                    ) {
                        Text("Rect")
                    }
                    ThemedButton(
                        onClick = {},
                        shape = asymmetricShape,
                        modifier = Modifier.testTag("bevel_btn_asymmetric"),
                    ) {
                        Text("Asymmetric")
                    }
                    ThemedButton(
                        onClick = {},
                        shape = customGenericShape,
                        modifier = Modifier.testTag("bevel_btn_generic"),
                    ) {
                        Text("Generic")
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val defaultBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_btn_default").fetchSemanticsNode()).single()
        assertEquals(10.dp, defaultBevel.cornerRadius)
        assertEquals(10.dp, defaultBevel.bottomCornerRadius)
        assertNull(defaultBevel.cornerRadii)
        assertFalse(defaultBevel.omitBottomEdgeWhenFlat)

        val circleBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_btn_circle").fetchSemanticsNode()).single()
        assertEquals(999.dp, circleBevel.cornerRadius)
        assertEquals(999.dp, circleBevel.bottomCornerRadius)
        assertNull(circleBevel.cornerRadii)
        assertFalse(circleBevel.omitBottomEdgeWhenFlat)

        val chipBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_btn_chip").fetchSemanticsNode()).single()
        assertEquals(999.dp, chipBevel.cornerRadius)
        assertEquals(999.dp, chipBevel.bottomCornerRadius)
        assertNull(chipBevel.cornerRadii)
        assertFalse(chipBevel.omitBottomEdgeWhenFlat)

        val largeBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_btn_large").fetchSemanticsNode()).single()
        assertEquals(18.dp, largeBevel.cornerRadius)
        assertEquals(18.dp, largeBevel.bottomCornerRadius)
        assertNull(largeBevel.cornerRadii)

        val mediumBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_btn_medium").fetchSemanticsNode()).single()
        assertEquals(12.dp, mediumBevel.cornerRadius)
        assertEquals(12.dp, mediumBevel.bottomCornerRadius)
        assertNull(mediumBevel.cornerRadii)

        val rectBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_btn_rect").fetchSemanticsNode()).single()
        assertEquals(0.dp, rectBevel.cornerRadius)
        assertEquals(0.dp, rectBevel.bottomCornerRadius)
        assertNull(rectBevel.cornerRadii)
        assertFalse(
            "RectangleShape button must keep all four bevel edges (omitBottomEdgeWhenFlat = false)",
            rectBevel.omitBottomEdgeWhenFlat,
        )

        val asymmetricBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_btn_asymmetric").fetchSemanticsNode()).single()
        assertEquals(
            SurfaceCornerRadii(
                topStart = 16.dp,
                topEnd = 6.dp,
                bottomEnd = 12.dp,
                bottomStart = 4.dp,
            ),
            asymmetricBevel.cornerRadii,
        )
        assertEquals(16.dp, asymmetricBevel.cornerRadius)
        assertEquals(12.dp, asymmetricBevel.bottomCornerRadius)
        assertFalse(asymmetricBevel.omitBottomEdgeWhenFlat)

        val genericBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_btn_generic").fetchSemanticsNode()).single()
        assertEquals(LayoutPacks.SKEUOMORPH.cornerSmall.coerceAtLeast(8.dp), genericBevel.cornerRadius)
        assertEquals(LayoutPacks.SKEUOMORPH.cornerSmall.coerceAtLeast(8.dp), genericBevel.bottomCornerRadius)
        assertNull(genericBevel.cornerRadii)

        // Non-Skeuomorph packs attach zero RoundedTactileBevelElements.
        for (nonSkeuoPack in listOf(LayoutPacks.WIN95, LayoutPacks.DEFAULT)) {
            composeRule.runOnUiThread { pack = nonSkeuoPack }
            composeRule.waitForIdle()
            for (tag in listOf("bevel_btn_default", "bevel_btn_circle", "bevel_btn_rect", "bevel_btn_asymmetric")) {
                assertTrue(
                    "${nonSkeuoPack.key} $tag must attach zero RoundedTactileBevelElements",
                    collectRoundedBevels(composeRule.onNodeWithTag(tag).fetchSemanticsNode()).isEmpty(),
                )
            }
        }
    }

    @Test
    fun themedChipPropagatesResolvedShapeRadiiToRoundedTactileBevelUnderSkeuomorph() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        val asymmetricShape = RoundedCornerShape(
            topStart = 16.dp,
            topEnd = 6.dp,
            bottomEnd = 12.dp,
            bottomStart = 4.dp,
        )
        val customGenericShape = GenericShape { size, _ ->
            moveTo(0f, 0f)
            lineTo(size.width, 0f)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = pack) {
                val look = LocalLinkpointLook.current
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedChip(
                        onClick = {},
                        label = { Text("Default") },
                        modifier = Modifier.testTag("bevel_chip_default"),
                    )
                    ThemedChip(
                        onClick = {},
                        label = { Text("ChipShape") },
                        shape = look.chipShape,
                        modifier = Modifier.testTag("bevel_chip_look_chip"),
                    )
                    ThemedChip(
                        onClick = {},
                        label = { Text("BadgeShape") },
                        shape = look.badgeShape,
                        modifier = Modifier.testTag("bevel_chip_look_badge"),
                    )
                    ThemedChip(
                        onClick = {},
                        label = { Text("Circle") },
                        shape = CircleShape,
                        modifier = Modifier.testTag("bevel_chip_circle"),
                    )
                    ThemedChip(
                        onClick = {},
                        label = { Text("Custom8") },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.testTag("bevel_chip_custom_8"),
                    )
                    ThemedChip(
                        onClick = {},
                        label = { Text("Rect") },
                        shape = RectangleShape,
                        modifier = Modifier.testTag("bevel_chip_rect"),
                    )
                    ThemedChip(
                        onClick = {},
                        label = { Text("Asymmetric") },
                        shape = asymmetricShape,
                        modifier = Modifier.testTag("bevel_chip_asymmetric"),
                    )
                    ThemedChip(
                        onClick = {},
                        label = { Text("Generic") },
                        shape = customGenericShape,
                        modifier = Modifier.testTag("bevel_chip_generic"),
                    )
                }
            }
        }

        composeRule.waitForIdle()

        for (pillTag in listOf("bevel_chip_default", "bevel_chip_look_chip", "bevel_chip_look_badge", "bevel_chip_circle")) {
            val pillBevel = collectRoundedBevels(composeRule.onNodeWithTag(pillTag).fetchSemanticsNode()).single()
            assertEquals("$pillTag must resolve 999.dp cornerRadius", 999.dp, pillBevel.cornerRadius)
            assertEquals("$pillTag must resolve 999.dp bottomCornerRadius", 999.dp, pillBevel.bottomCornerRadius)
            assertNull("$pillTag must keep cornerRadii null", pillBevel.cornerRadii)
            assertFalse("$pillTag must keep omitBottomEdgeWhenFlat = false", pillBevel.omitBottomEdgeWhenFlat)
            assertFalse("$pillTag must keep drawRim = false", pillBevel.drawRim)
        }

        val custom8Bevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_chip_custom_8").fetchSemanticsNode()).single()
        assertEquals(8.dp, custom8Bevel.cornerRadius)
        assertEquals(8.dp, custom8Bevel.bottomCornerRadius)
        assertNull(custom8Bevel.cornerRadii)
        assertFalse(custom8Bevel.omitBottomEdgeWhenFlat)

        val rectBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_chip_rect").fetchSemanticsNode()).single()
        assertEquals(0.dp, rectBevel.cornerRadius)
        assertEquals(0.dp, rectBevel.bottomCornerRadius)
        assertNull(rectBevel.cornerRadii)
        assertFalse(
            "RectangleShape chip must keep all four bevel edges (omitBottomEdgeWhenFlat = false)",
            rectBevel.omitBottomEdgeWhenFlat,
        )

        val asymmetricBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_chip_asymmetric").fetchSemanticsNode()).single()
        assertEquals(
            SurfaceCornerRadii(
                topStart = 16.dp,
                topEnd = 6.dp,
                bottomEnd = 12.dp,
                bottomStart = 4.dp,
            ),
            asymmetricBevel.cornerRadii,
        )
        assertEquals(16.dp, asymmetricBevel.cornerRadius)
        assertEquals(12.dp, asymmetricBevel.bottomCornerRadius)
        assertFalse(asymmetricBevel.omitBottomEdgeWhenFlat)

        val genericBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_chip_generic").fetchSemanticsNode()).single()
        assertEquals(LayoutPacks.SKEUOMORPH.cornerSmall.coerceAtLeast(10.dp), genericBevel.cornerRadius)
        assertEquals(LayoutPacks.SKEUOMORPH.cornerSmall.coerceAtLeast(10.dp), genericBevel.bottomCornerRadius)
        assertNull(genericBevel.cornerRadii)
        assertFalse(genericBevel.omitBottomEdgeWhenFlat)

        // Non-Skeuomorph packs attach zero RoundedTactileBevelElements.
        for (nonSkeuoPack in listOf(LayoutPacks.WIN95, LayoutPacks.DEFAULT)) {
            composeRule.runOnUiThread { pack = nonSkeuoPack }
            composeRule.waitForIdle()
            for (tag in listOf("bevel_chip_default", "bevel_chip_look_chip", "bevel_chip_rect", "bevel_chip_asymmetric")) {
                assertTrue(
                    "${nonSkeuoPack.key} $tag must attach zero RoundedTactileBevelElements",
                    collectRoundedBevels(composeRule.onNodeWithTag(tag).fetchSemanticsNode()).isEmpty(),
                )
            }
        }
    }

    @Test
    fun themedFilledTonalIconButtonPropagatesResolvedShapeRadiiToRoundedTactileBevelUnderSkeuomorph() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        val asymmetricShape = RoundedCornerShape(
            topStart = 16.dp,
            topEnd = 6.dp,
            bottomEnd = 12.dp,
            bottomStart = 4.dp,
        )
        val customGenericShape = GenericShape { size, _ ->
            moveTo(0f, 0f)
            lineTo(size.width, 0f)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = pack) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        modifier = Modifier.testTag("bevel_icon_default"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Default")
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.testTag("bevel_icon_camera_hud_8"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Camera HUD 8dp")
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        shape = CircleShape,
                        modifier = Modifier.testTag("bevel_icon_circle"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Circle")
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.testTag("bevel_icon_large"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Large")
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        shape = RectangleShape,
                        modifier = Modifier.testTag("bevel_icon_rect"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Rect")
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        shape = asymmetricShape,
                        modifier = Modifier.testTag("bevel_icon_asymmetric"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Asymmetric")
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        shape = customGenericShape,
                        modifier = Modifier.testTag("bevel_icon_generic"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Generic")
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val defaultBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_icon_default").fetchSemanticsNode()).single()
        assertEquals(10.dp, defaultBevel.cornerRadius)
        assertEquals(10.dp, defaultBevel.bottomCornerRadius)
        assertNull(defaultBevel.cornerRadii)
        assertFalse(defaultBevel.omitBottomEdgeWhenFlat)

        val cameraHudBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_icon_camera_hud_8").fetchSemanticsNode()).single()
        assertEquals(8.dp, cameraHudBevel.cornerRadius)
        assertEquals(8.dp, cameraHudBevel.bottomCornerRadius)
        assertNull(cameraHudBevel.cornerRadii)
        assertFalse(cameraHudBevel.omitBottomEdgeWhenFlat)

        val circleBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_icon_circle").fetchSemanticsNode()).single()
        assertEquals(999.dp, circleBevel.cornerRadius)
        assertEquals(999.dp, circleBevel.bottomCornerRadius)
        assertNull(circleBevel.cornerRadii)
        assertFalse(circleBevel.omitBottomEdgeWhenFlat)

        val largeBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_icon_large").fetchSemanticsNode()).single()
        assertEquals(18.dp, largeBevel.cornerRadius)
        assertEquals(18.dp, largeBevel.bottomCornerRadius)
        assertNull(largeBevel.cornerRadii)

        val rectBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_icon_rect").fetchSemanticsNode()).single()
        assertEquals(0.dp, rectBevel.cornerRadius)
        assertEquals(0.dp, rectBevel.bottomCornerRadius)
        assertNull(rectBevel.cornerRadii)
        assertFalse(
            "RectangleShape icon button must keep all four bevel edges (omitBottomEdgeWhenFlat = false)",
            rectBevel.omitBottomEdgeWhenFlat,
        )

        val asymmetricBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_icon_asymmetric").fetchSemanticsNode()).single()
        assertEquals(
            SurfaceCornerRadii(
                topStart = 16.dp,
                topEnd = 6.dp,
                bottomEnd = 12.dp,
                bottomStart = 4.dp,
            ),
            asymmetricBevel.cornerRadii,
        )
        assertEquals(16.dp, asymmetricBevel.cornerRadius)
        assertEquals(12.dp, asymmetricBevel.bottomCornerRadius)
        assertFalse(asymmetricBevel.omitBottomEdgeWhenFlat)

        val genericBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_icon_generic").fetchSemanticsNode()).single()
        assertEquals(LayoutPacks.SKEUOMORPH.cornerSmall.coerceAtLeast(8.dp), genericBevel.cornerRadius)
        assertEquals(LayoutPacks.SKEUOMORPH.cornerSmall.coerceAtLeast(8.dp), genericBevel.bottomCornerRadius)
        assertNull(genericBevel.cornerRadii)
        assertFalse(genericBevel.omitBottomEdgeWhenFlat)

        // Non-Skeuomorph packs attach zero RoundedTactileBevelElements.
        for (nonSkeuoPack in listOf(LayoutPacks.WIN95, LayoutPacks.DEFAULT)) {
            composeRule.runOnUiThread { pack = nonSkeuoPack }
            composeRule.waitForIdle()
            for (tag in listOf("bevel_icon_default", "bevel_icon_camera_hud_8", "bevel_icon_rect", "bevel_icon_asymmetric")) {
                assertTrue(
                    "${nonSkeuoPack.key} $tag must attach zero RoundedTactileBevelElements",
                    collectRoundedBevels(composeRule.onNodeWithTag(tag).fetchSemanticsNode()).isEmpty(),
                )
            }
        }
    }

    @Test
    fun themedTextFieldPropagatesResolvedShapeRadiiToRoundedTactileBevelUnderSkeuomorph() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        val asymmetricShape = RoundedCornerShape(
            topStart = 16.dp,
            topEnd = 6.dp,
            bottomEnd = 12.dp,
            bottomStart = 4.dp,
        )
        val customGenericShape = GenericShape { size, _ ->
            moveTo(0f, 0f)
            lineTo(size.width, 0f)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = pack) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedTextField(
                        value = "",
                        onValueChange = {},
                        label = { Text("Search emojis") },
                        errorMessage = "No matching emojis",
                        isError = true,
                        singleLine = true,
                        shape = MaterialTheme.shapes.extraLarge,
                        modifier = Modifier.fillMaxWidth().testTag("bevel_tf_extra_large"),
                    )
                    ThemedTextField(
                        value = "",
                        onValueChange = {},
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("bevel_tf_default"),
                    )
                    ThemedTextField(
                        value = "",
                        onValueChange = {},
                        singleLine = true,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().testTag("bevel_tf_circle"),
                    )
                    ThemedTextField(
                        value = "",
                        onValueChange = {},
                        singleLine = true,
                        shape = RectangleShape,
                        modifier = Modifier.fillMaxWidth().testTag("bevel_tf_rect"),
                    )
                    ThemedTextField(
                        value = "",
                        onValueChange = {},
                        singleLine = true,
                        shape = asymmetricShape,
                        modifier = Modifier.fillMaxWidth().testTag("bevel_tf_asymmetric"),
                    )
                    ThemedTextField(
                        value = "",
                        onValueChange = {},
                        singleLine = true,
                        shape = customGenericShape,
                        modifier = Modifier.fillMaxWidth().testTag("bevel_tf_generic"),
                    )
                }
            }
        }

        composeRule.waitForIdle()

        val extraLargeNode = composeRule.onNodeWithTag("bevel_tf_extra_large")
        val extraLargeBevel = collectRoundedBevels(extraLargeNode.fetchSemanticsNode()).single()
        assertEquals(18.dp, extraLargeBevel.cornerRadius)
        assertEquals(18.dp, extraLargeBevel.bottomCornerRadius)
        assertNull(extraLargeBevel.cornerRadii)
        assertFalse("ThemedTextField must stay recessed (raised = false)", extraLargeBevel.raised)
        assertFalse("ThemedTextField must suppress rim (drawRim = false)", extraLargeBevel.drawRim)
        assertFalse(extraLargeBevel.omitBottomEdgeWhenFlat)
        val _ = composeRule.onNodeWithText("Search emojis").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("No matching emojis").assertIsDisplayed()
        val extraLargeBounds = extraLargeNode.getBoundsInRoot()
        assertTrue(
            "ThemedTextField with label and error must keep positive unclipped bounds",
            extraLargeBounds.width > 0.dp && extraLargeBounds.height >= 48.dp,
        )

        val defaultBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_tf_default").fetchSemanticsNode()).single()
        assertEquals(10.dp, defaultBevel.cornerRadius)
        assertEquals(10.dp, defaultBevel.bottomCornerRadius)
        assertNull(defaultBevel.cornerRadii)
        assertFalse(defaultBevel.raised)
        assertFalse(defaultBevel.drawRim)
        assertFalse(defaultBevel.omitBottomEdgeWhenFlat)

        val circleBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_tf_circle").fetchSemanticsNode()).single()
        assertEquals(999.dp, circleBevel.cornerRadius)
        assertEquals(999.dp, circleBevel.bottomCornerRadius)
        assertNull(circleBevel.cornerRadii)
        assertFalse(circleBevel.omitBottomEdgeWhenFlat)

        val rectBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_tf_rect").fetchSemanticsNode()).single()
        assertEquals(0.dp, rectBevel.cornerRadius)
        assertEquals(0.dp, rectBevel.bottomCornerRadius)
        assertNull(rectBevel.cornerRadii)
        assertFalse(
            "RectangleShape text field must keep all four bevel edges (omitBottomEdgeWhenFlat = false)",
            rectBevel.omitBottomEdgeWhenFlat,
        )

        val asymmetricBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_tf_asymmetric").fetchSemanticsNode()).single()
        assertEquals(
            SurfaceCornerRadii(
                topStart = 16.dp,
                topEnd = 6.dp,
                bottomEnd = 12.dp,
                bottomStart = 4.dp,
            ),
            asymmetricBevel.cornerRadii,
        )
        assertEquals(16.dp, asymmetricBevel.cornerRadius)
        assertEquals(12.dp, asymmetricBevel.bottomCornerRadius)
        assertFalse(asymmetricBevel.omitBottomEdgeWhenFlat)

        val genericBevel = collectRoundedBevels(composeRule.onNodeWithTag("bevel_tf_generic").fetchSemanticsNode()).single()
        assertEquals(LayoutPacks.SKEUOMORPH.cornerSmall.coerceAtLeast(8.dp), genericBevel.cornerRadius)
        assertEquals(LayoutPacks.SKEUOMORPH.cornerSmall.coerceAtLeast(8.dp), genericBevel.bottomCornerRadius)
        assertNull(genericBevel.cornerRadii)
        assertFalse(genericBevel.omitBottomEdgeWhenFlat)

        // Non-Skeuomorph packs attach zero RoundedTactileBevelElements.
        for (nonSkeuoPack in listOf(LayoutPacks.WIN95, LayoutPacks.DEFAULT)) {
            composeRule.runOnUiThread { pack = nonSkeuoPack }
            composeRule.waitForIdle()
            for (tag in listOf("bevel_tf_extra_large", "bevel_tf_default", "bevel_tf_rect", "bevel_tf_asymmetric")) {
                assertTrue(
                    "${nonSkeuoPack.key} $tag must attach zero RoundedTactileBevelElements",
                    collectRoundedBevels(composeRule.onNodeWithTag(tag).fetchSemanticsNode()).isEmpty(),
                )
            }
        }
    }

    @Test
    fun skeuomorphFloaterCaptionButtonsAndDefaultControlsUseCalibratedRimAndPropagateDisabledState() {
        var useLight by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = pack, highContrastOverride = highContrast) {
                val look = LocalLinkpointLook.current
                val chrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
                val borderlessChrome = chrome.copy(actionButtonBorderWidth = 0.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FloaterCaptionButton(
                        chrome = borderlessChrome,
                        icon = Icons.Filled.MoreVert,
                        contentDescription = "Enabled floater action",
                        onClick = {},
                        enabled = true,
                        chromeTestTag = "floater_caption_enabled",
                    )
                    FloaterCaptionButton(
                        chrome = borderlessChrome,
                        icon = Icons.Filled.MoreVert,
                        contentDescription = "Disabled floater action",
                        onClick = {},
                        enabled = false,
                        chromeTestTag = "floater_caption_disabled",
                    )
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        enabled = true,
                        modifier = Modifier.testTag("tonal_rim_enabled"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Enabled tonal")
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.testTag("tonal_rim_disabled"),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Disabled tonal")
                    }
                }
            }
        }

        for (light in listOf(true, false)) {
            for (hc in listOf(false, true)) {
                composeRule.runOnUiThread {
                    pack = LayoutPacks.SKEUOMORPH
                    useLight = light
                    highContrast = hc
                }
                composeRule.waitForIdle()

                val (enabledFloaterRounded, _) = collectBevelElementsBetweenLayouts(
                    descendantLayout = composeRule
                        .onNodeWithContentDescription("Enabled floater action", useUnmergedTree = true)
                        .fetchSemanticsNode()
                        .layoutInfo,
                    ancestorLayout = composeRule
                        .onNodeWithTag("floater_caption_enabled", useUnmergedTree = true)
                        .fetchSemanticsNode()
                        .layoutInfo,
                )
                val enabledFloaterBevel = enabledFloaterRounded.single()
                assertNull(
                    "FloaterCaptionButton must not override rimColor with raw outlineVariant (light=$light, hc=$hc)",
                    enabledFloaterBevel.rimColor,
                )
                assertTrue("Enabled FloaterCaptionButton must draw calibrated rim (light=$light, hc=$hc)", enabledFloaterBevel.drawRim)
                assertTrue("Enabled FloaterCaptionButton must propagate enabled = true (light=$light, hc=$hc)", enabledFloaterBevel.enabled)

                val (disabledFloaterRounded, _) = collectBevelElementsBetweenLayouts(
                    descendantLayout = composeRule
                        .onNodeWithContentDescription("Disabled floater action", useUnmergedTree = true)
                        .fetchSemanticsNode()
                        .layoutInfo,
                    ancestorLayout = composeRule
                        .onNodeWithTag("floater_caption_disabled", useUnmergedTree = true)
                        .fetchSemanticsNode()
                        .layoutInfo,
                )
                val disabledFloaterBevel = disabledFloaterRounded.single()
                assertNull(
                    "Disabled FloaterCaptionButton must use default calibrated rimColor (light=$light, hc=$hc)",
                    disabledFloaterBevel.rimColor,
                )
                assertTrue("Disabled FloaterCaptionButton must keep drawRim = true (light=$light, hc=$hc)", disabledFloaterBevel.drawRim)
                assertFalse("Disabled FloaterCaptionButton must propagate enabled = false (light=$light, hc=$hc)", disabledFloaterBevel.enabled)

                val enabledTonalBevel = collectRoundedBevels(
                    composeRule.onNodeWithTag("tonal_rim_enabled").fetchSemanticsNode(),
                ).single()
                assertNull("Enabled ThemedFilledTonalIconButton must use default calibrated rimColor (light=$light, hc=$hc)", enabledTonalBevel.rimColor)
                assertTrue(enabledTonalBevel.drawRim)
                assertTrue(enabledTonalBevel.enabled)

                val disabledTonalBevel = collectRoundedBevels(
                    composeRule.onNodeWithTag("tonal_rim_disabled").fetchSemanticsNode(),
                ).single()
                assertNull("Disabled ThemedFilledTonalIconButton must use default calibrated rimColor (light=$light, hc=$hc)", disabledTonalBevel.rimColor)
                assertTrue(disabledTonalBevel.drawRim)
                assertFalse(disabledTonalBevel.enabled)
            }
        }

        // Sharp retro bevel packs must preserve retroBevelChrome / bevel3DFrame without RoundedTactileBevelElement.
        composeRule.runOnUiThread {
            pack = LayoutPacks.WIN95
            useLight = true
            highContrast = false
        }
        composeRule.waitForIdle()
        val (win95Rounded, win95Sharp) = collectBevelElementsBetweenLayouts(
            descendantLayout = composeRule
                .onNodeWithContentDescription("Enabled floater action", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo,
            ancestorLayout = composeRule
                .onNodeWithTag("floater_caption_enabled", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo,
        )
        assertTrue(
            "WIN95 FloaterCaptionButton must not install RoundedTactileBevelElement",
            win95Rounded.isEmpty(),
        )
        assertTrue(
            "WIN95 FloaterCaptionButton must retain sharp retro bevel chrome",
            win95Sharp.isNotEmpty(),
        )
    }
}
