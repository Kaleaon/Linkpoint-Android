package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedAccordionSectionAccessibilityRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun resetViewerResourceBridgeNamedProviders() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun headingRoleAndStateDescriptionCoexistAcrossDefaultLcarsMetroAndTerminalPacks() {
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        val packs = listOf(LayoutPacks.DEFAULT, lcarsLayout, LayoutPacks.METRO, LayoutPacks.TERMINAL)
        val sampleTitle = "Atmosphere & Lighting"
        var activePack by mutableStateOf(packs.first())
        var expanded by mutableStateOf(false)
        var isHeading by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = activePack,
            ) {
                ThemedAccordionSection(
                    title = sampleTitle,
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    isHeading = isHeading,
                    modifier = Modifier.testTag("lib_heading_accordion_header"),
                ) {
                    Text("Accordion Body")
                }
            }
        }

        for (pack in packs) {
            composeRule.runOnUiThread {
                activePack = pack
                expanded = false
                isHeading = true
            }
            composeRule.waitForIdle()

            val header = composeRule.onNodeWithTag("lib_heading_accordion_header")
            val _ = header.assertIsDisplayed()
            val _ = header.assertHeightIsAtLeast(48.dp)
            val _ = header.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))

            if (pack == LayoutPacks.TERMINAL) {
                val descriptions = header.fetchSemanticsNode().config
                    .getOrNull(SemanticsProperties.ContentDescription)
                    .orEmpty()
                assertTrue(
                    "Terminal accordion must preserve natural-case title in merged ContentDescription, got $descriptions",
                    sampleTitle in descriptions,
                )
            }

            if (pack == LayoutPacks.METRO) {
                val barBounds = composeRule.onNodeWithTag("section_title_metro_bar", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getBoundsInRoot()
                val textBounds = composeRule.onNodeWithText(sampleTitle.lowercase(), useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getBoundsInRoot()
                assertTrue(
                    "Metro title (${textBounds.left}) must not overlap Metro bar (${barBounds.right})",
                    textBounds.left >= barBounds.right,
                )
            }

            val _ = header.performClick()
            composeRule.waitForIdle()

            val _ = header.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        }

        composeRule.runOnUiThread { isHeading = false }
        composeRule.waitForIdle()

        val optedOutHeader = composeRule.onNodeWithTag("lib_heading_accordion_header")
        val _ = optedOutHeader.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Heading))
        val _ = optedOutHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val _ = optedOutHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
    }

    @Test
    fun longTitleSummaryAccessoryAndBadgesWrapAndReflowWithoutClippingAt320dpAnd200PercentFontScale() {
        val longTitle = "Atmosphere, Volumetric Fog & Aurora Post-Processing"
        val dynamicSummary = "180k ARC · 60 FPS · Custom Golden Hour Environment Preset"

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first { !it.light },
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(modifier = Modifier.width(320.dp)) {
                        ThemedAccordionSection(
                            title = longTitle,
                            summary = dynamicSummary,
                            expanded = false,
                            onToggle = {},
                            activeCount = 2,
                            count = 5,
                            activeBadgeTestTag = "lib_reflow_active_badge",
                            countBadgeTestTag = "lib_reflow_count_badge",
                            headerAccessory = {
                                Text(
                                    text = "Preview",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.testTag("lib_reflow_header_accessory"),
                                )
                            },
                            modifier = Modifier.testTag("lib_reflow_accordion_header"),
                        ) {
                            Text("Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val header = composeRule.onNodeWithTag("lib_reflow_accordion_header")
        val _ = header.assertIsDisplayed()
        val _ = header.assertHeightIsAtLeast(48.dp)
        val headerBounds = header.getBoundsInRoot()

        val titleNode = composeRule.onNodeWithText(longTitle, useUnmergedTree = true)
        val _ = titleNode.assertIsDisplayed()
        val titleLayouts = mutableListOf<TextLayoutResult>()
        val _ = titleNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(titleLayouts)
        assertEquals("Expected single title TextLayoutResult", 1, titleLayouts.size)
        val titleLayout = titleLayouts.single()
        assertFalse(
            "Accordion title must wrap without visual overflow at 200% font scale and 320.dp width " +
                "(didOverflowWidth=${titleLayout.didOverflowWidth}, didOverflowHeight=${titleLayout.didOverflowHeight}, " +
                "lineCount=${titleLayout.lineCount}, size=${titleLayout.size}, maxWidth=${titleLayout.layoutInput.constraints.maxWidth}, " +
                "fontScale=${titleLayout.layoutInput.density.fontScale})",
            titleLayout.hasVisualOverflow,
        )

        val summaryNode = composeRule.onNodeWithText(dynamicSummary, useUnmergedTree = true)
        val _ = summaryNode.assertIsDisplayed()
        val summaryLayouts = mutableListOf<TextLayoutResult>()
        val _ = summaryNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(summaryLayouts)
        assertEquals("Expected single summary TextLayoutResult", 1, summaryLayouts.size)
        assertFalse(
            "Accordion summary must wrap without visual overflow at 200% font scale and 320.dp width",
            summaryLayouts.single().hasVisualOverflow,
        )

        val summaryBounds = summaryNode.getBoundsInRoot()
        for (tag in listOf("lib_reflow_header_accessory", "lib_reflow_active_badge", "lib_reflow_count_badge")) {
            val badgeNode = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
            val _ = badgeNode.assertIsDisplayed()
            val badgeBounds = badgeNode.getBoundsInRoot()
            assertTrue(
                "$tag (${badgeBounds.top}) must reflow below summary (${summaryBounds.bottom}) at 200% font scale",
                badgeBounds.top >= summaryBounds.bottom - 1.dp,
            )
            assertTrue(
                "$tag right edge (${badgeBounds.right}) must stay within header right edge (${headerBounds.right})",
                badgeBounds.right <= headerBounds.right + 1.dp,
            )
        }
    }

    @Test
    fun badgesMergeDescriptiveLocalizedSemanticsAndHonorCustomOverrides() {
        var customActiveDescription by mutableStateOf<String?>(null)
        var customCountDescription by mutableStateOf<String?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.DEFAULT,
            ) {
                ThemedAccordionSection(
                    title = "Camera & Photo",
                    expanded = false,
                    onToggle = {},
                    activeCount = 2,
                    count = 5,
                    activeBadgeContentDescription = customActiveDescription,
                    countBadgeContentDescription = customCountDescription,
                    activeBadgeTestTag = "lib_semantic_active_badge",
                    countBadgeTestTag = "lib_semantic_count_badge",
                    modifier = Modifier.testTag("lib_semantic_accordion_header"),
                ) {
                    Text("Body")
                }
            }
        }
        composeRule.waitForIdle()

        val defaultDescriptions = composeRule.onNodeWithTag("lib_semantic_accordion_header")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            .orEmpty()
        assertTrue(
            "Default active badge must merge descriptive localized label 'Active (2)', got $defaultDescriptions",
            "Active (2)" in defaultDescriptions,
        )
        assertTrue(
            "Default count badge must merge descriptive localized label '5 items', got $defaultDescriptions",
            "5 items" in defaultDescriptions,
        )
        assertFalse(
            "Merged ContentDescription must not contain bare active integer '2', got $defaultDescriptions",
            "2" in defaultDescriptions,
        )
        assertFalse(
            "Merged ContentDescription must not contain bare count integer '5', got $defaultDescriptions",
            "5" in defaultDescriptions,
        )

        composeRule.runOnUiThread {
            customActiveDescription = "2 active tools"
            customCountDescription = "5 tools"
        }
        composeRule.waitForIdle()

        val customDescriptions = composeRule.onNodeWithTag("lib_semantic_accordion_header")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription)
            .orEmpty()
        assertTrue(
            "Custom active badge override must be merged, got $customDescriptions",
            "2 active tools" in customDescriptions,
        )
        assertTrue(
            "Custom count badge override must be merged, got $customDescriptions",
            "5 tools" in customDescriptions,
        )
        assertFalse(
            "Default active label must not remain when overridden, got $customDescriptions",
            "Active (2)" in customDescriptions,
        )
        assertFalse(
            "Default count label must not remain when overridden, got $customDescriptions",
            "5 items" in customDescriptions,
        )
    }

    private fun subtreeModifiersForTag(tag: String): List<Modifier> {
        val rootNode = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val rootLayout = rootNode.layoutInfo
        val visited = LinkedHashSet<LayoutInfo>()
        fun collectUpToRoot(start: LayoutInfo?) {
            var current = start
            while (current != null && visited.add(current)) {
                if (current == rootLayout) break
                current = current.parentInfo
            }
        }
        fun walkSemantics(node: SemanticsNode) {
            collectUpToRoot(node.layoutInfo)
            node.children.forEach(::walkSemantics)
        }
        walkSemantics(rootNode)
        val out = mutableListOf<Modifier>()
        visited.forEach { info ->
            info.getModifierInfo().forEach { modInfo ->
                modInfo.modifier.foldIn(Unit) { _, element ->
                    out += element
                }
            }
        }
        return out
    }

    @Test
    fun skeuomorphAccordionHeaderDepressesRoundedTactileBevelOnPressAndRestoresOnReleaseAndCancel() {
        var expanded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                ThemedAccordionSection(
                    title = "Lighting & Shadows",
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    containerModifier = Modifier.testTag("skeuo_accordion_container"),
                    modifier = Modifier.testTag("skeuo_accordion_header"),
                ) {
                    Text("Body")
                }
            }
        }
        composeRule.waitForIdle()

        val header = composeRule.onNodeWithTag("skeuo_accordion_header")
        val _ = header.assertIsDisplayed()
        val _ = header.assertHeightIsAtLeast(48.dp)
        val _ = header.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))

        fun headerTactileBevel(): RoundedTactileBevelElement = subtreeModifiersForTag("skeuo_accordion_container")
            .filterIsInstance<RoundedTactileBevelElement>()
            .single()

        assertTrue("Skeuomorph accordion header must start raised", headerTactileBevel().raised)

        val _ = header.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertFalse("Skeuomorph accordion header must depress bevel while pressed", headerTactileBevel().raised)

        val _ = header.performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertTrue("Skeuomorph accordion header must restore raised bevel on cancel while collapsed", headerTactileBevel().raised)
        assertFalse("Canceled press must not toggle expanded state", expanded)

        val _ = header.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertFalse("Skeuomorph accordion header must depress bevel while pressed", headerTactileBevel().raised)

        val _ = header.performTouchInput { up() }
        composeRule.waitForIdle()
        assertFalse(
            "Skeuomorph accordion header must keep sunken bevel while expanded by default",
            headerTactileBevel().raised,
        )
        assertTrue("Release must toggle expanded state", expanded)
        val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))

        val _ = header.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertFalse("Skeuomorph accordion header must remain depressed on press while expanded", headerTactileBevel().raised)

        val _ = header.performTouchInput { up() }
        composeRule.waitForIdle()
        assertTrue("Skeuomorph accordion header must restore raised bevel when collapsed", headerTactileBevel().raised)
        assertFalse("Second release must collapse accordion", expanded)
        val _ = header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
    }

    @Test
    fun skeuomorphAccordionRespectsInvertBevelWhenExpandedFalseAndEnabledFalse() {
        var expanded by mutableStateOf(false)
        var invertBevelWhenExpanded by mutableStateOf(false)
        var enabled by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                ThemedAccordionSection(
                    title = "UV Transforms",
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    enabled = enabled,
                    invertBevelWhenExpanded = invertBevelWhenExpanded,
                    containerModifier = Modifier.testTag("skeuo_opt_accordion_container"),
                    modifier = Modifier.testTag("skeuo_opt_accordion_header"),
                ) {
                    Text("Body")
                }
            }
        }
        composeRule.waitForIdle()

        val header = composeRule.onNodeWithTag("skeuo_opt_accordion_header")

        fun headerTactileBevel(): RoundedTactileBevelElement = subtreeModifiersForTag("skeuo_opt_accordion_container")
            .filterIsInstance<RoundedTactileBevelElement>()
            .single()

        assertTrue(headerTactileBevel().raised)
        assertTrue(headerTactileBevel().enabled)

        val _ = header.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertFalse(headerTactileBevel().raised)

        val _ = header.performTouchInput { up() }
        composeRule.waitForIdle()
        assertTrue("Release must toggle expanded state", expanded)
        assertTrue(
            "When invertBevelWhenExpanded = false, expanded accordion must restore raised bevel",
            headerTactileBevel().raised,
        )

        composeRule.runOnUiThread {
            expanded = false
            invertBevelWhenExpanded = true
            enabled = false
        }
        composeRule.waitForIdle()
        assertFalse(
            "Disabled accordion header must forward enabled = false to RoundedTactileBevelElement",
            headerTactileBevel().enabled,
        )
        assertTrue("Collapsed disabled accordion header must stay raised", headerTactileBevel().raised)

        val _ = header.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue(
            "Disabled accordion header must not depress bevel while pressed",
            headerTactileBevel().raised,
        )
        val _ = header.performTouchInput { cancel() }
        composeRule.waitForIdle()
    }

    @Test
    fun retroBevelAccordionHeadersInvertBevel3DFrameOnPressAndRestoreOnReleaseAndCancel() {
        val sharpPacks = listOf(
            LayoutPacks.ALL.first { it.navChrome == NavChrome.WIN95_CLASSIC },
            LayoutPacks.ALL.first { it.navChrome == NavChrome.WINAMP_CLASSIC },
        )
        var activePack by mutableStateOf(sharpPacks.first())
        var expanded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = activePack,
            ) {
                ThemedAccordionSection(
                    title = "Render Quality",
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    containerModifier = Modifier.testTag("retro_accordion_container"),
                    modifier = Modifier.testTag("retro_accordion_header"),
                ) {
                    Text("Body")
                }
            }
        }

        fun headerSharpBevel(): Bevel3DFrameElement = subtreeModifiersForTag("retro_accordion_container")
            .filterIsInstance<Bevel3DFrameElement>()
            .single()

        for (pack in sharpPacks) {
            composeRule.runOnUiThread {
                activePack = pack
                expanded = false
            }
            composeRule.waitForIdle()

            val header = composeRule.onNodeWithTag("retro_accordion_header")
            val _ = header.assertIsDisplayed()
            val _ = header.assertHeightIsAtLeast(48.dp)
            assertFalse("${pack.key} accordion header must start raised (sunken = false)", headerSharpBevel().sunken)

            val _ = header.performTouchInput { down(center) }
            composeRule.waitForIdle()
            assertTrue("${pack.key} accordion header must sink bevel3DFrame while pressed", headerSharpBevel().sunken)

            val _ = header.performTouchInput { cancel() }
            composeRule.waitForIdle()
            assertFalse("${pack.key} accordion header must restore raised bevel3DFrame on cancel while collapsed", headerSharpBevel().sunken)
            assertFalse("${pack.key} canceled press must not toggle expanded state", expanded)

            val _ = header.performTouchInput { down(center) }
            composeRule.waitForIdle()
            assertTrue("${pack.key} accordion header must sink bevel3DFrame while pressed", headerSharpBevel().sunken)

            val _ = header.performTouchInput { up() }
            composeRule.waitForIdle()
            assertTrue("${pack.key} accordion header must keep sunken bevel3DFrame while expanded", headerSharpBevel().sunken)
            assertTrue("${pack.key} release must toggle expanded state", expanded)

            val _ = header.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val _ = header.performTouchInput { up() }
            composeRule.waitForIdle()
            assertFalse("${pack.key} accordion header must restore raised bevel3DFrame when collapsed", headerSharpBevel().sunken)
            assertFalse("${pack.key} second release must collapse accordion", expanded)
        }
    }

    @Test
    fun nonBevelAccordionPacksSkipPressCollectionAndKeepBevelRaisedWithoutRecomposition() {
        val nonBevelPacks = listOf(LayoutPacks.DEFAULT, LayoutPacks.M3_EXPRESSIVE)
        var activePack by mutableStateOf(nonBevelPacks.first())
        val sharedInteractionSource = MutableInteractionSource()
        var bevelRaisedRecompositionCount = 0
        var lastObservedBevelRaised = false
        var expanded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = activePack,
            ) {
                val look = LocalLinkpointLook.current
                lastObservedBevelRaised = rememberBevelRaised(
                    look = look,
                    interactionSource = sharedInteractionSource,
                )
                bevelRaisedRecompositionCount += 1

                ThemedAccordionSection(
                    title = "General Preferences",
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    interactionSource = sharedInteractionSource,
                    containerModifier = Modifier.testTag("non_bevel_accordion_container"),
                    modifier = Modifier.testTag("non_bevel_accordion_header"),
                ) {
                    Text("Body")
                }
            }
        }

        for (pack in nonBevelPacks) {
            composeRule.runOnUiThread {
                activePack = pack
                expanded = false
            }
            composeRule.waitForIdle()

            val modifiers = subtreeModifiersForTag("non_bevel_accordion_container")
            assertTrue(
                "${pack.key} must not install RoundedTactileBevelElement",
                modifiers.none { it is RoundedTactileBevelElement },
            )
            assertTrue(
                "${pack.key} must not install Bevel3DFrameElement",
                modifiers.none { it is Bevel3DFrameElement },
            )
            assertTrue("${pack.key} must keep bevelRaised = true", lastObservedBevelRaised)

            val countBeforePress = bevelRaisedRecompositionCount
            val press = PressInteraction.Press(Offset.Zero)
            runBlocking {
                sharedInteractionSource.emit(press)
            }
            composeRule.waitForIdle()
            assertTrue("${pack.key} must keep bevelRaised = true while pressed", lastObservedBevelRaised)
            assertEquals(
                "${pack.key} must not recompose rememberBevelRaised on press",
                countBeforePress,
                bevelRaisedRecompositionCount,
            )

            runBlocking {
                sharedInteractionSource.emit(PressInteraction.Release(press))
            }
            composeRule.waitForIdle()
            assertEquals(
                "${pack.key} must not recompose rememberBevelRaised on release",
                countBeforePress,
                bevelRaisedRecompositionCount,
            )
        }
    }

    @Test
    fun dangerSharpBevelAccordionHeaderPreservesSemanticBorderWithInsetBevelAndPressPolarityTransitions() {
        val sharpPacks = listOf(
            LayoutPacks.ALL.first { it.navChrome == NavChrome.WINAMP_CLASSIC },
            LayoutPacks.ALL.first { it.navChrome == NavChrome.WIN95_CLASSIC },
        )
        var activePack by mutableStateOf(sharpPacks.first())
        var highContrast by mutableStateOf(false)
        var isDanger by mutableStateOf(true)
        var expanded by mutableStateOf(false)
        var expectedBorderWidth by mutableStateOf(0.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val (_, policy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.CARD,
                    containerColor = resolveThemedAccordionHeaderSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        isDanger = isDanger,
                        highContrast = highContrast,
                    ),
                    borderColor = resolveThemedAccordionHeaderBorderColor(
                        isDanger = isDanger,
                        colorScheme = cs,
                    ),
                )
                expectedBorderWidth = policy.surfaceBorder?.width ?: 0.dp
                ThemedAccordionSection(
                    title = "Danger Moderation",
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    isDanger = isDanger,
                    containerModifier = Modifier.testTag("danger_bevel_accordion_container"),
                    modifier = Modifier.testTag("danger_bevel_accordion_header"),
                ) {
                    Text("Danger Body")
                }
            }
        }

        fun headerSharpBevel(): Bevel3DFrameElement = subtreeModifiersForTag("danger_bevel_accordion_container")
            .filterIsInstance<Bevel3DFrameElement>()
            .single()

        fun headerBorderModifierCount(): Int = subtreeModifiersForTag("danger_bevel_accordion_container")
            .count { it.javaClass.name.contains("BorderModifier") }

        for (pack in sharpPacks) {
            for (hc in listOf(false, true)) {
                composeRule.runOnUiThread {
                    activePack = pack
                    highContrast = hc
                    isDanger = true
                    expanded = false
                }
                composeRule.waitForIdle()

                val tag = "${pack.key}(hc=$hc)"
                val header = composeRule.onNodeWithTag("danger_bevel_accordion_header")
                val _ = header.assertIsDisplayed()
                val _ = header.assertHeightIsAtLeast(48.dp)

                assertTrue("$tag danger accordion must resolve a positive semantic border width", expectedBorderWidth > 0.dp)
                assertTrue(
                    "$tag danger accordion must retain outer semantic BorderModifier alongside bevel3DFrame",
                    headerBorderModifierCount() >= 1,
                )
                val restingBevel = headerSharpBevel()
                assertFalse("$tag danger accordion must start raised (sunken = false)", restingBevel.sunken)
                assertEquals(
                    "$tag danger accordion bevel3DFrame outerInset must match semantic border width to prevent overlap",
                    expectedBorderWidth,
                    restingBevel.outerInset,
                )

                val _ = header.performTouchInput { down(center) }
                composeRule.waitForIdle()
                val pressedBevel = headerSharpBevel()
                assertTrue("$tag danger accordion must sink bevel3DFrame while pressed", pressedBevel.sunken)
                assertEquals(
                    "$tag pressed danger accordion must preserve outerInset",
                    expectedBorderWidth,
                    pressedBevel.outerInset,
                )

                val _ = header.performTouchInput { cancel() }
                composeRule.waitForIdle()
                val canceledBevel = headerSharpBevel()
                assertFalse("$tag danger accordion must restore raised bevel3DFrame on cancel while collapsed", canceledBevel.sunken)
                assertEquals(
                    "$tag canceled danger accordion must preserve outerInset",
                    expectedBorderWidth,
                    canceledBevel.outerInset,
                )
                assertFalse("$tag canceled press must not toggle expanded state", expanded)

                val _ = header.performTouchInput { down(center) }
                composeRule.waitForIdle()
                assertTrue("$tag danger accordion must sink bevel3DFrame while pressed", headerSharpBevel().sunken)

                val _ = header.performTouchInput { up() }
                composeRule.waitForIdle()
                val expandedBevel = headerSharpBevel()
                assertTrue("$tag danger accordion must keep sunken bevel3DFrame while expanded", expandedBevel.sunken)
                assertEquals(
                    "$tag expanded danger accordion must preserve outerInset",
                    expectedBorderWidth,
                    expandedBevel.outerInset,
                )
                assertTrue("$tag release must toggle expanded state", expanded)

                val _ = header.performTouchInput { down(center) }
                composeRule.waitForIdle()
                val _ = header.performTouchInput { up() }
                composeRule.waitForIdle()
                val collapsedBevel = headerSharpBevel()
                assertFalse("$tag danger accordion must restore raised bevel3DFrame when collapsed", collapsedBevel.sunken)
                assertEquals(
                    "$tag collapsed danger accordion must preserve outerInset",
                    expectedBorderWidth,
                    collapsedBevel.outerInset,
                )
                assertFalse("$tag second release must collapse accordion", expanded)

                // Neutral non-danger accordion stays free of flat outer border and keeps 0.dp bevel inset.
                composeRule.runOnUiThread {
                    isDanger = false
                }
                composeRule.waitForIdle()
                assertEquals("$tag neutral accordion must have 0.dp expected border width", 0.dp, expectedBorderWidth)
                assertEquals("$tag neutral accordion must suppress flat BorderModifier", 0, headerBorderModifierCount())
                assertEquals(
                    "$tag neutral accordion bevel3DFrame must keep outerInset == 0.dp",
                    0.dp,
                    headerSharpBevel().outerInset,
                )
            }
        }
    }
}
