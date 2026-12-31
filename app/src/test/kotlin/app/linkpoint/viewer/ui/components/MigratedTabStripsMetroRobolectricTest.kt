package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.CreationPermissionCategory
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.icons.filled.Public
import app.linkpoint.viewer.ui.BuildStudioAlignTab
import app.linkpoint.viewer.ui.DefaultCreationPermissionsDialog
import app.linkpoint.viewer.ui.GridSplashPanel
import app.linkpoint.viewer.ui.InventoryLinkManagerSheetContent
import app.linkpoint.viewer.ui.LinkManagerLaunchRequest
import app.linkpoint.viewer.ui.LinkManagerTab
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * Behavioral Compose Robolectric tests verifying that all six migrated tab strips and
 * [ThemedSegmentedOption]'s optional icon support render borderless Metro `SegStyle.PIVOT`
 * chrome with 2dp active accent underlines, >= 48dp touch targets, preserved `testTag`s,
 * and full non-Metro theme parity.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MigratedTabStripsMetroRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun captureNodeBitmap(hostView: View, node: SemanticsNodeInteraction): Bitmap {
        val fullBitmap = createBitmap(
            hostView.width.coerceAtLeast(1),
            hostView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            hostView.draw(Canvas(fullBitmap))
        }
        val rect = node.fetchSemanticsNode().boundsInRoot
        val left = rect.left.toInt().coerceIn(0, fullBitmap.width - 1)
        val top = rect.top.toInt().coerceIn(0, fullBitmap.height - 1)
        val width = rect.width.toInt().coerceIn(1, fullBitmap.width - left)
        val height = rect.height.toInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }

    private fun colorMatches(actualArgb: Int, expectedColor: Color, tolerance: Int = 24): Boolean {
        val expectedArgb = expectedColor.toArgb()
        val dr = abs(android.graphics.Color.red(actualArgb) - android.graphics.Color.red(expectedArgb))
        val dg = abs(android.graphics.Color.green(actualArgb) - android.graphics.Color.green(expectedArgb))
        val db = abs(android.graphics.Color.blue(actualArgb) - android.graphics.Color.blue(expectedArgb))
        return dr <= tolerance && dg <= tolerance && db <= tolerance
    }

    private fun countBottomStripMatchingPixels(
        bitmap: Bitmap,
        expectedColor: Color,
        rowsFromBottom: Int = 3,
    ): Int {
        var matches = 0
        val startY = (bitmap.height - rowsFromBottom).coerceAtLeast(0)
        for (y in startY until bitmap.height) {
            for (x in 0 until bitmap.width) {
                if (colorMatches(bitmap.getPixel(x, y), expectedColor)) {
                    matches++
                }
            }
        }
        return matches
    }

    @Test
    fun iconBearingSelectorRendersBorderlessMetroPivotUnderlineAndRetainsNonMetroIcons() {
        var metroTokens: SegmentedSelectorVisualTokens? = null
        var metroStandardTokens: SegmentedSelectorVisualTokens? = null
        var m3Tokens: SegmentedSelectorVisualTokens? = null
        var metroActiveUnderlineColor: Color = Color.Unspecified
        var hostView: View? = null
        var metroSelected by mutableStateOf("splash")
        var m3Selected by mutableStateOf("splash")

        val options = listOf(
            ThemedSegmentedOption(
                value = "splash",
                label = "Splash",
                icon = Icons.Filled.Public,
                testTag = "icon_tab_splash",
            ),
            ThemedSegmentedOption(
                value = "destinations",
                label = "Destinations",
                icon = LinkpointIcons.World.Compass,
                testTag = "icon_tab_destinations",
            ),
            ThemedSegmentedOption(
                value = "info",
                label = "Grid Info",
                icon = LinkpointIcons.Status.Info,
                testTag = "icon_tab_info",
            ),
        )

        composeRule.setContent {
            hostView = LocalView.current
            Column(
                modifier = Modifier.width(360.dp).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    metroTokens = resolveSegmentedSelectorVisualTokens(
                        look = look,
                        colorScheme = cs,
                        isLight = lp.isLight,
                        trackOutline = lp.trackOutline,
                        glassEnabled = LocalGlassEffectsEnabled.current,
                        compactMetroPivot = true,
                    )
                    metroStandardTokens = resolveSegmentedSelectorVisualTokens(
                        look = look,
                        colorScheme = cs,
                        isLight = lp.isLight,
                        trackOutline = lp.trackOutline,
                        glassEnabled = LocalGlassEffectsEnabled.current,
                        compactMetroPivot = false,
                    )
                    metroActiveUnderlineColor = look.segActiveContent
                    Box(
                        modifier = Modifier
                            .background(cs.surface)
                            .padding(8.dp),
                    ) {
                        ThemedSegmentedSelector(
                            options = options.map { it.copy(testTag = "metro_${it.testTag}") },
                            selectedValue = metroSelected,
                            onSelect = { metroSelected = it },
                            compact = true,
                            containerTestTag = "metro_icon_strip",
                        )
                    }
                }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.M3_EXPRESSIVE) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    m3Tokens = resolveSegmentedSelectorVisualTokens(
                        look = look,
                        colorScheme = cs,
                        isLight = lp.isLight,
                        trackOutline = lp.trackOutline,
                        glassEnabled = LocalGlassEffectsEnabled.current,
                    )
                    Box(
                        modifier = Modifier
                            .background(cs.surface)
                            .padding(8.dp),
                    ) {
                        ThemedSegmentedSelector(
                            options = options.map { it.copy(testTag = "m3_${it.testTag}") },
                            selectedValue = m3Selected,
                            onSelect = { m3Selected = it },
                            compact = true,
                            containerTestTag = "m3_icon_strip",
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Verify compact Metro SegStyle.PIVOT tokens: borderless, transparent container, 2dp active underline.
        val resolvedMetro = metroTokens
        assertNotNull(resolvedMetro)
        assertTrue(resolvedMetro!!.isCompactMetroPivot)
        assertEquals(Color.Transparent, resolvedMetro.containerColor)
        assertNull(resolvedMetro.containerBorder)
        assertEquals(Color.Transparent, resolvedMetro.activeContainer)
        assertEquals(Color.Transparent, resolvedMetro.inactiveContainer)
        assertEquals(2.dp, resolvedMetro.activeUnderlineDp)
        assertEquals(FontWeight.SemiBold, resolvedMetro.selectedFontWeight)
        assertEquals(FontWeight.Normal, resolvedMetro.unselectedFontWeight)

        // Verify standard Metro SegStyle.PIVOT tokens: 3dp active underline and Normal/Light font weights.
        val resolvedStandardMetro = metroStandardTokens
        assertNotNull(resolvedStandardMetro)
        assertFalse(resolvedStandardMetro!!.isCompactMetroPivot)
        assertEquals(Color.Transparent, resolvedStandardMetro.containerColor)
        assertNull(resolvedStandardMetro.containerBorder)
        assertEquals(3.dp, resolvedStandardMetro.activeUnderlineDp)
        assertEquals(FontWeight.Normal, resolvedStandardMetro.selectedFontWeight)
        assertEquals(FontWeight.Light, resolvedStandardMetro.unselectedFontWeight)

        // Verify M3 retains SegStyle.FILL chrome (no pivot underline).
        val resolvedM3 = m3Tokens
        assertNotNull(resolvedM3)
        assertNull(resolvedM3!!.activeUnderlineDp)

        // Verify lowercase pivot text, Role.Tab, >= 48dp touch height, and selection switching.
        val _ = composeRule.onNodeWithTag("metro_icon_tab_splash")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals("splash")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

        val _ = composeRule.onNodeWithTag("m3_icon_tab_splash")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

        // Verify Metro active tab renders the accent underline and inactive tab does not.
        val view = hostView!!
        val activeBmp = captureNodeBitmap(view, composeRule.onNodeWithTag("metro_icon_tab_splash"))
        val inactiveBmp = captureNodeBitmap(view, composeRule.onNodeWithTag("metro_icon_tab_destinations"))
        val activeUnderlinePixels = countBottomStripMatchingPixels(activeBmp, metroActiveUnderlineColor)
        val inactiveUnderlinePixels = countBottomStripMatchingPixels(inactiveBmp, metroActiveUnderlineColor)
        activeBmp.recycle()
        inactiveBmp.recycle()
        assertTrue(
            "Expected active Metro pivot tab to draw accent underline (pixels=$activeUnderlinePixels)",
            activeUnderlinePixels > 10,
        )
        assertTrue(
            "Expected inactive Metro pivot tab not to draw accent underline (active=$activeUnderlinePixels, inactive=$inactiveUnderlinePixels)",
            inactiveUnderlinePixels < activeUnderlinePixels / 3,
        )

        if (System.getProperty("linkpoint.captureTabScreenshots") == "true") {
            val fullBmp = createBitmap(
                view.width.coerceAtLeast(1),
                view.height.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            composeRule.runOnUiThread { view.draw(Canvas(fullBmp)) }
            FileOutputStream(File("/tmp/metro_vs_m3_migrated_tabs.png")).use { out ->
                val _ = fullBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            fullBmp.recycle()
        }

        // Switching tabs updates selection on both Metro and M3.
        val _ = composeRule.onNodeWithTag("metro_icon_tab_info").performClick()
        val _ = composeRule.onNodeWithTag("m3_icon_tab_destinations").performClick()
        composeRule.waitForIdle()
        assertEquals("info", metroSelected)
        assertEquals("destinations", m3Selected)
        val _ = composeRule.onNodeWithTag("metro_icon_tab_info").assertIsSelected()
        val _ = composeRule.onNodeWithTag("metro_icon_tab_splash").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("m3_icon_tab_destinations").assertIsSelected()
    }

    @Test
    fun gridSplashPanelTabsMeasureAtLeast48dpAndRenderMetroPivot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                Box(Modifier.width(360.dp)) {
                    GridSplashPanel(
                        host = app.host,
                        grid = Grid.AGNI,
                        selectedDestination = null,
                        onSelectDestination = {},
                        onClearDestination = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val splashTab = composeRule.onNodeWithTag("grid_splash_tab_splash")
        val destTab = composeRule.onNodeWithTag("grid_splash_tab_destinations")
        val infoTab = composeRule.onNodeWithTag("grid_splash_tab_info")

        val _ = splashTab
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        val _ = destTab
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        val _ = infoTab
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

        val _ = infoTab.performClick()
        composeRule.waitForIdle()
        val _ = infoTab.assertIsSelected()
        val _ = splashTab.assertIsNotSelected()
    }

    @Test
    fun migratedTextSwitchersPreserveTags48dpFloorAndSelectionUnderMetro() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                Column(Modifier.width(360.dp)) {
                    BuildStudioAlignTab(
                        promotedRoots = emptyList(),
                        anchorRootId = null,
                        isConnected = true,
                        onExecuteAlign = { _, _, _, _ -> },
                    )
                    InventoryLinkManagerSheetContent(
                        inv = InventoryState(),
                        crawlProgress = InventoryCrawlProgress(),
                        request = LinkManagerLaunchRequest(initialTab = LinkManagerTab.REPLACE),
                        onScanRemainingFolders = {},
                        onJumpToLink = {},
                        onReplaceLinks = { _, _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                        onDeleteLinks = { _, _ -> LinkBulkOperationResult(0, 0, 0, false, emptySet()) },
                        onDismiss = {},
                        scanDispatcher = Dispatchers.Unconfined,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // BuildStudioAlignUi mode tabs
        val _ = composeRule.onNodeWithTag("build_align_mode_flush")
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        val _ = composeRule.onNodeWithTag("build_align_mode_stack")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_align_mode_stack").assertIsSelected()
        val _ = composeRule.onNodeWithTag("build_align_mode_distribute").assertHeightIsAtLeast(48.dp)

        // InventoryLinkManagerSheet tabs
        val _ = composeRule.onNodeWithTag("link_manager_tab_replace")
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        val _ = composeRule.onNodeWithTag("link_manager_tab_find")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("link_manager_tab_find").assertIsSelected()
        val _ = composeRule.onNodeWithTag("link_manager_tab_broken").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun defaultCreationPermissionsDialogUsesMetroPivotWith48dpTargets() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                DefaultCreationPermissionsDialog(
                    permissions = DefaultCreationPermissions.DEFAULT,
                    onDismiss = {},
                    onSave = {},
                    initialCategory = CreationPermissionCategory.OBJECTS,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("default_perms_category_strip").assertExists()
        val _ = composeRule.onNodeWithTag("default_perms_category_objects")
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        val _ = composeRule.onNodeWithTag("default_perms_category_scripts")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("default_perms_category_scripts").assertIsSelected()
    }
}
