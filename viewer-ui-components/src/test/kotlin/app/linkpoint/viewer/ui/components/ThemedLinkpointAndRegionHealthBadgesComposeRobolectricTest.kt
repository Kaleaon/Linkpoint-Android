package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class ThemedLinkpointAndRegionHealthBadgesComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun linkpointBadgeHonorsAll21PacksBadgeRoleBordersAndContrastFloors() {
        assertEquals(21, NavChrome.entries.size)
        assertEquals(21, LayoutPacks.ALL.size)

        val representativePalettes = listOf(
            Palettes.ALL.first(),
            Palettes.byKey("deco"),
            Palettes.byKey("pipboy"),
            Palettes.byKey("aero"),
        ).distinctBy { it.key }

        for (palette in representativePalettes) {
            for (pack in LayoutPacks.ALL) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                    val look = LookResolver.resolve(
                        layout = pack,
                        colorScheme = cs,
                        extra = extra,
                        paletteEffects = palette.effects,
                        highContrast = highContrast,
                    )
                    val style = resolveLinkpointBadgeStyle(
                        extra = extra,
                        look = look,
                        colorScheme = cs,
                        highContrast = highContrast,
                        hostBackdropColor = look.cardContrastSurface,
                    )
                    val (surfaceStyle, surfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = look.surfaceTreatment == SurfaceTreatment.FROSTED,
                        role = ThemedSurfaceRole.BADGE,
                        shape = style.shape,
                        containerColor = style.containerColor,
                        contentColor = style.contentColor,
                        border = style.border,
                        useDefaultBorder = true,
                    )

                    assertEquals(
                        "LinkpointBadge must use look.badgeShape for ${pack.key}",
                        look.badgeShape,
                        surfaceStyle.shape,
                    )
                    assertEquals(0.dp, surfacePolicy.tonalElevation)
                    assertEquals(0.dp, surfacePolicy.shadowElevation)

                    val expectedTextFloor = ColorContrast.textFloor(highContrast)
                    val textRatio = ColorContrast.contrastRatio(style.contentColor, style.containerColor)
                    assertTrue(
                        "LinkpointBadge text contrast ${"%.2f".format(textRatio)} < $expectedTextFloor for ${palette.key}/${pack.key}/hc=$highContrast",
                        textRatio >= expectedTextFloor - 0.01,
                    )

                    if (highContrast) {
                        val hcBorder = requireNotNull(style.border) {
                            "LinkpointBadge must render a border in High Contrast for ${pack.key}"
                        }
                        assertEquals(look.controlBorderWidth, hcBorder.width)
                        val borderColor = (hcBorder.brush as SolidColor).value
                        val borderRatio = ColorContrast.compositedContrastRatio(borderColor, style.containerColor)
                        assertTrue(
                            "High Contrast LinkpointBadge border contrast ${"%.2f".format(borderRatio)} < 3.0 for ${palette.key}/${pack.key}",
                            borderRatio >= ColorContrast.WCAG_AA_CHROME - 0.01,
                        )
                    } else if (look.chromeProfile == ChromeProfile.BRUTALIST) {
                        assertNotNull(
                            "Brutalist LinkpointBadge must preserve look.cardBorder",
                            style.border,
                        )
                        assertNotNull(
                            "Brutalist LinkpointBadge surfacePolicy must retain a surface border",
                            surfacePolicy.surfaceBorder,
                        )
                    } else {
                        assertEquals(look.cardBorder, style.border)
                    }
                }
            }
        }
    }

    @Test
    fun regionHealthBadgeHonorsAll21PacksContrastFloorsAndDotBorderRules() {
        assertEquals(21, LayoutPacks.ALL.size)

        val representativePalettes = listOf(
            Palettes.ALL.first(),
            Palettes.byKey("deco"),
            Palettes.byKey("pipboy"),
            Palettes.byKey("aero"),
        ).distinctBy { it.key }

        for (palette in representativePalettes) {
            for (pack in LayoutPacks.ALL) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                    val look = LookResolver.resolve(
                        layout = pack,
                        colorScheme = cs,
                        extra = extra,
                        paletteEffects = palette.effects,
                        highContrast = highContrast,
                    )
                    val expectedTextFloor = ColorContrast.textFloor(highContrast)
                    val expectedChromeFloor = ColorContrast.chromeFloor(highContrast)
                    val hostBackdrops = listOf(
                        null,
                        look.cardContrastSurface,
                        cs.surfaceContainerHigh,
                    )
                    for (health in listOf(MapTiles.RegionHealth.ONLINE, MapTiles.RegionHealth.OFFLINE)) {
                        for (hostBackdrop in hostBackdrops) {
                            val style = resolveRegionHealthBadgeStyle(
                                health = health,
                                look = look,
                                colorScheme = cs,
                                highContrast = highContrast,
                                hostBackdropColor = hostBackdrop,
                            )
                            assertEquals(look.hudStatusIndicatorShape, style.dotShape)
                            val checkSurface = hostBackdrop ?: look.cardContrastSurface
                            val labelRatio = ColorContrast.contrastRatio(style.labelColor, checkSurface)
                            assertTrue(
                                "RegionHealthBadge label contrast ${"%.2f".format(labelRatio)} < $expectedTextFloor for ${palette.key}/${pack.key}/hc=$highContrast/$health",
                                labelRatio >= expectedTextFloor - 0.01,
                            )
                            if (highContrast || look.chromeProfile == ChromeProfile.BRUTALIST) {
                                val dotBorder = requireNotNull(style.dotBorder) {
                                    "RegionHealthBadge dot must have a border in HC/Brutalist for ${pack.key}/hc=$highContrast"
                                }
                                assertEquals(look.controlBorderWidth, dotBorder.width)
                                val borderColor = (dotBorder.brush as SolidColor).value
                                val borderRatio = ColorContrast.compositedContrastRatio(borderColor, checkSurface)
                                assertTrue(
                                    "RegionHealthBadge dot border contrast ${"%.2f".format(borderRatio)} < $expectedChromeFloor for ${palette.key}/${pack.key}/hc=$highContrast",
                                    borderRatio >= expectedChromeFloor - 0.01,
                                )
                            } else {
                                assertNull(
                                    "RegionHealthBadge dot stays borderless outside HC/Brutalist for ${pack.key}",
                                    style.dotBorder,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun linkpointBadgeAndRegionHealthBadgeScaleCleanlyAt2xFontScaleAndHighContrast() {
        var fontScale by mutableFloatStateOf(1.0f)
        var highContrast by mutableStateOf(false)
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activePack,
                    highContrastOverride = highContrast,
                ) {
                    ThemedSurface(role = ThemedSurfaceRole.CARD) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            LinkpointBadge(
                                count = 128,
                                contentDescription = "128 unread",
                                tag = "themed_linkpoint_badge",
                            )
                            LinkpointBadge(
                                count = 0,
                                tag = "hidden_linkpoint_badge",
                            )
                            RegionHealthBadge(
                                health = MapTiles.RegionHealth.ONLINE,
                                testTag = "themed_region_online",
                            )
                            RegionHealthBadge(
                                health = MapTiles.RegionHealth.OFFLINE,
                                testTag = "themed_region_offline",
                            )
                            RegionHealthBadge(
                                health = MapTiles.RegionHealth.UNKNOWN,
                                testTag = "hidden_region_unknown",
                            )
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("themed_linkpoint_badge")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("128 unread")
        val _ = composeRule.onNodeWithText("99+").assertIsDisplayed()
        composeRule.onNodeWithTag("hidden_linkpoint_badge").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("themed_region_online")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("Online")
        val _ = composeRule.onNodeWithTag("themed_region_offline")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("Offline")
        composeRule.onNodeWithTag("hidden_region_unknown").assertDoesNotExist()

        val badgeBounds1x = composeRule.onNodeWithTag("themed_linkpoint_badge").fetchSemanticsNode().boundsInRoot
        val regionBounds1x = composeRule.onNodeWithTag("themed_region_online").fetchSemanticsNode().boundsInRoot
        assertTrue("1x LinkpointBadge height should be >= 18px", badgeBounds1x.height >= 17.5f)

        composeRule.runOnIdle {
            fontScale = 2.0f
            highContrast = true
            activePack = LayoutPacks.LIQUID_GLASS
        }
        composeRule.waitForIdle()

        val badgeBounds2x = composeRule.onNodeWithTag("themed_linkpoint_badge").fetchSemanticsNode().boundsInRoot
        val regionBounds2x = composeRule.onNodeWithTag("themed_region_online").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "2.0x LinkpointBadge height (${badgeBounds2x.height}) must scale to >= 36px",
            badgeBounds2x.height >= 35.5f,
        )
        assertTrue(
            "2.0x LinkpointBadge width (${badgeBounds2x.width}) must grow beyond 1x (${badgeBounds1x.width})",
            badgeBounds2x.width > badgeBounds1x.width,
        )
        assertTrue(
            "2.0x RegionHealthBadge height (${regionBounds2x.height}) must grow beyond 1x (${regionBounds1x.height})",
            regionBounds2x.height > regionBounds1x.height,
        )
        assertEquals(36.dp, scaledAvatarSize(18.dp, 2.0f))
        assertEquals(16.dp, scaledAvatarSize(8.dp, 2.0f))

        composeRule.runOnIdle {
            activePack = LayoutPacks.FRUTIGER_AERO
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("themed_linkpoint_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_region_online").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_region_offline").assertIsDisplayed()
    }

    @Test
    fun compactTranscriptJumpPillAndFrostedHostRenderThemedBadges() {
        var capturedHighContrast = false
        var capturedBadgeColor = Color.Unspecified
        var capturedLabelColor = Color.Unspecified

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("pipboy"),
                    layout = LayoutPacks.PIP_BOY,
                    highContrastOverride = true,
                    largeTypeEnabled = true,
                ) {
                    capturedHighContrast = LocalHighContrastEnabled.current
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val extra = LocalLinkpoint.current
                    capturedBadgeColor = resolveLinkpointBadgeStyle(
                        extra = extra,
                        look = look,
                        colorScheme = cs,
                        highContrast = capturedHighContrast,
                    ).contentColor
                    capturedLabelColor = resolveRegionHealthBadgeStyle(
                        health = MapTiles.RegionHealth.ONLINE,
                        look = look,
                        colorScheme = cs,
                        highContrast = capturedHighContrast,
                    ).labelColor

                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        modifier = Modifier.testTag("pipboy_badge_host"),
                    ) {
                        Box(modifier = Modifier.padding(8.dp)) {
                            TranscriptJumpToBottomPill(
                                visible = true,
                                unreadBelowCount = 12,
                                onClick = {},
                                compact = true,
                                testTag = "compact_jump_pill_hc",
                            )
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("compact_jump_pill_hc").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("12").assertIsDisplayed()
        assertTrue(capturedHighContrast)
        assertTrue(capturedBadgeColor != Color.Unspecified)
        assertTrue(capturedLabelColor != Color.Unspecified)
    }

    @Test
    fun linkpointBadgeIncludeSemanticsFalseClearsBadgeFromMergedParentAndPreservesUnmergedTag() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .testTag("parent_pill_button")
                            .semantics {
                                stateDescription = "Open, 7 unread"
                            }
                            .clickable(role = Role.Button, onClick = {}),
                    ) {
                        Text("Inbox")
                        LinkpointBadge(
                            count = 7,
                            tag = "suppressed_badge",
                            includeSemantics = false,
                        )
                    }
                    LinkpointBadge(
                        count = 3,
                        tag = "default_badge",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val parentConfig = composeRule.onNodeWithTag("parent_pill_button").fetchSemanticsNode().config
        assertEquals(Role.Button, parentConfig.getOrNull(SemanticsProperties.Role))
        assertEquals("Open, 7 unread", parentConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(listOf("Inbox"), parentConfig.getOrNull(SemanticsProperties.Text)?.map { it.text })
        assertNull(parentConfig.getOrNull(SemanticsProperties.ContentDescription))

        composeRule.onNodeWithTag("suppressed_badge").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("suppressed_badge", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("7", useUnmergedTree = true).assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("default_badge")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("3 unread")
    }
}
