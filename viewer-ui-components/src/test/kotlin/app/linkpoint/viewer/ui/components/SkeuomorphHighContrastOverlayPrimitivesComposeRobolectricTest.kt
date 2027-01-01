package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.layout.ModifierInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Unit and Compose Robolectric regression tests verifying that high-contrast Skeuomorph mode
 * suppresses drop shadows and 6dp tonal washouts across shared overlay primitives while
 * preserving standard Skeuomorph elevation and retro sharp-bevel packs.
 */
@RunWith(RobolectricTestRunner::class)
class SkeuomorphHighContrastOverlayPrimitivesComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun lightPalette() = Palettes.ALL.first { it.light }

    private fun darkPalette() = Palettes.ALL.first { !it.light }

    private fun ModifierInfo.isNonZeroShadowModifier(): Boolean {
        val text = modifier.toString()
        val className = modifier::class.java.simpleName
        if (className.contains("Shadow", ignoreCase = true)) {
            return !text.contains("elevation=0.0.dp")
        }
        val match = Regex("""shadowElevation=([0-9]+(?:\.[0-9]+)?)""").find(text)
        val value = match?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 0f
        return value > 0f
    }

    private fun subtreeModifierInfosForTag(tag: String): List<ModifierInfo> {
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
        return visited.flatMap { it.getModifierInfo() }
    }

    @Test
    fun overlayPrimitiveResolversZeroShadowAndTonalElevationInHighContrastSkeuomorph() {
        for (palette in listOf(lightPalette(), darkPalette())) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH, scheme)

            val standardLook = LookResolver.resolve(
                layout = LayoutPacks.SKEUOMORPH,
                colorScheme = scheme,
                extra = extra,
                highContrast = false,
            )
            val hcLook = LookResolver.resolve(
                layout = LayoutPacks.SKEUOMORPH,
                colorScheme = scheme,
                extra = extra,
                highContrast = true,
            )

            // Standard Skeuomorph keeps 12dp dialog, 10dp bottom sheet, 8dp tool panel / HUD surface, and 6dp tonal.
            val standardDialogElev = chromeElevationFor(
                shadowPolicy = standardLook.shadowPolicy,
                elevatedShadow = 12.dp,
                bevelShadow = 3.dp,
                flatOverlayChrome = standardLook.flatOverlayChrome,
            )
            val standardSheetElev = chromeElevationFor(
                shadowPolicy = standardLook.shadowPolicy,
                elevatedShadow = 10.dp,
                bevelShadow = 2.dp,
                flatOverlayChrome = standardLook.flatOverlayChrome,
            )
            val standardPanelElev = chromeElevationFor(
                shadowPolicy = standardLook.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
                flatOverlayChrome = standardLook.flatOverlayChrome,
            )
            assertEquals(ChromeElevation(tonal = 6.dp, shadow = 12.dp), standardDialogElev)
            assertEquals(ChromeElevation(tonal = 6.dp, shadow = 10.dp), standardSheetElev)
            assertEquals(ChromeElevation(tonal = 6.dp, shadow = 8.dp), standardPanelElev)

            // High-contrast Skeuomorph collapses all four chromeElevationFor tiers to 0.dp tonal and 0.dp shadow.
            for (elevatedShadow in listOf(12.dp, 10.dp, 8.dp)) {
                val hcElev = chromeElevationFor(
                    shadowPolicy = hcLook.shadowPolicy,
                    elevatedShadow = elevatedShadow,
                    bevelShadow = 2.dp,
                    flatOverlayChrome = hcLook.flatOverlayChrome,
                )
                assertEquals(
                    "HC Skeuomorph chromeElevationFor($elevatedShadow) must be 0.dp tonal and 0.dp shadow",
                    ChromeElevation(tonal = 0.dp, shadow = 0.dp),
                    hcElev,
                )
            }

            // Snackbar: 6dp in standard Skeuomorph, 0dp shadow + 0dp tonal in high-contrast Skeuomorph.
            val standardSnackbar = resolveLinkpointSnackbarStyle(standardLook, scheme)
            val hcSnackbar = resolveLinkpointSnackbarStyle(hcLook, scheme)
            assertEquals(6.dp, standardSnackbar.elevation)
            assertEquals(0.dp, hcSnackbar.elevation)
            assertEquals(0.dp, hcSnackbar.tonalElevation)
            assertNotNull("HC Skeuomorph snackbar must keep contrast border", hcSnackbar.border)

            // Dropdown: positive shadow in standard Skeuomorph, 0dp shadow + 0dp tonal in high-contrast Skeuomorph.
            val standardDropdown = resolveThemedDropdownContainerStyle(standardLook)
            val hcDropdown = resolveThemedDropdownContainerStyle(hcLook)
            assertTrue("Standard Skeuomorph dropdown must keep positive shadow", standardDropdown.shadowElevation > 0.dp)
            assertEquals(0.dp, hcDropdown.shadowElevation)
            assertEquals(0.dp, hcDropdown.tonalElevation)
            assertNotNull("HC Skeuomorph dropdown must keep contrast border", hcDropdown.border)
        }
    }

    @Test
    fun panelChromeStyleAndComposedOverlaysEmitZeroShadowsInHighContrastSkeuomorph() {
        var highContrast by mutableStateOf(true)
        var capturedStyle by mutableStateOf<PanelChromeStyle?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = LayoutPacks.SKEUOMORPH,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                capturedStyle = panelChromeStyle(
                    pack = LayoutPacks.SKEUOMORPH,
                    accentColor = MaterialTheme.colorScheme.primary,
                    colorScheme = MaterialTheme.colorScheme,
                    typography = MaterialTheme.typography,
                    extra = LocalLinkpoint.current,
                    resolvedLook = look,
                    glassEnabled = true,
                )
                Column {
                    ThemedToolPanel(
                        title = "Tool Panel",
                        modifier = Modifier.testTag("hc_skeuo_tool_panel"),
                    ) {
                        Text("Panel body")
                    }
                    ThemedHudSurface(
                        modifier = Modifier.testTag("hc_skeuo_hud_surface"),
                    ) {
                        Text("HUD body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val hcStyle = requireNotNull(capturedStyle)
        assertTrue("HC Skeuomorph PanelChromeStyle must set flatOverlayChrome=true", hcStyle.flatOverlayChrome)
        assertNotNull("HC Skeuomorph PanelChromeStyle must keep contrast border", hcStyle.border)

        val _ = composeRule.onNodeWithTag("hc_skeuo_tool_panel").assertExists().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("hc_skeuo_hud_surface").assertExists().assertIsDisplayed()

        assertEquals(
            "HC Skeuomorph ThemedToolPanel must emit zero non-zero shadow modifiers",
            0,
            subtreeModifierInfosForTag("hc_skeuo_tool_panel").count { it.isNonZeroShadowModifier() },
        )
        assertEquals(
            "HC Skeuomorph ThemedHudSurface must emit zero non-zero shadow modifiers",
            0,
            subtreeModifierInfosForTag("hc_skeuo_hud_surface").count { it.isNonZeroShadowModifier() },
        )

        // Switching back to standard Skeuomorph restores non-flat overlay chrome and drop shadows.
        composeRule.runOnUiThread {
            highContrast = false
        }
        composeRule.waitForIdle()
        val standardStyle = requireNotNull(capturedStyle)
        assertFalse("Standard Skeuomorph PanelChromeStyle must keep flatOverlayChrome=false", standardStyle.flatOverlayChrome)
        assertEquals(ShadowPolicy.ELEVATED, standardStyle.shadowPolicy)
        assertTrue(
            "Standard Skeuomorph ThemedToolPanel must emit a drop shadow",
            subtreeModifierInfosForTag("hc_skeuo_tool_panel").any { it.isNonZeroShadowModifier() },
        )
        assertTrue(
            "Standard Skeuomorph ThemedHudSurface must emit a drop shadow",
            subtreeModifierInfosForTag("hc_skeuo_hud_surface").any { it.isNonZeroShadowModifier() },
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedDialogAndBottomSheetEmitZeroShadowsInHighContrastSkeuomorph() {
        var showDialog by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = LayoutPacks.SKEUOMORPH,
                highContrastOverride = true,
            ) {
                if (showDialog) {
                    ThemedDialog(
                        title = "HC Dialog",
                        onDismissRequest = {},
                        modifier = Modifier.testTag("hc_skeuo_dialog"),
                    ) {
                        Text("Dialog body")
                    }
                } else {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "HC Sheet",
                        modifier = Modifier.testTag("hc_skeuo_sheet"),
                    ) {
                        Text("Sheet body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNode(isDialog()).assertExists()
        val _ = composeRule.onNodeWithTag("hc_skeuo_dialog", useUnmergedTree = true).assertExists()
        assertEquals(
            "HC Skeuomorph ThemedDialog must emit zero non-zero shadow modifiers",
            0,
            subtreeModifierInfosForTag("hc_skeuo_dialog").count { it.isNonZeroShadowModifier() },
        )

        composeRule.runOnUiThread {
            showDialog = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hc_skeuo_sheet", useUnmergedTree = true).assertExists()
        assertEquals(
            "HC Skeuomorph ThemedBottomSheet must emit zero non-zero shadow modifiers",
            0,
            subtreeModifierInfosForTag("hc_skeuo_sheet").count { it.isNonZeroShadowModifier() },
        )
    }
}
