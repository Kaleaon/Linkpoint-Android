package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.saveCachedFavoriteLandmarks
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w480dp-h1400dp")
class LoginModeAndGridTilesComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun topModeToggleSwitchesBetweenGridLoginAndOfflineAndRestoresLastOnlineGrid() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.prefs.upsertSavedAccount(
            SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Alice Resident"),
        )
        host.savedAccounts.value = host.prefs.loadSavedAccounts()
        host.prefs.saveCachedFavoriteLandmarks(
            Grid.AGNI.key,
            "Alice Resident",
            listOf(CachedFavoriteLandmark("Alice Lounge", "Ahern", 128, 128, 30)),
        )
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Mode toggle is visible at top; online presets + custom tile are directly visible without dropdown.
        val _ = composeRule.onNodeWithTag("login_mode_grid").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_mode_offline").assertIsDisplayed()
        for (preset in Grid.ONLINE_PRESETS) {
            val _ = composeRule.onNodeWithTag("login_preset_grid_${preset.key}").assertExists()
        }
        composeRule.onNodeWithTag("login_preset_grid_${Grid.MY_WORLD.key}").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("login_secondary_options_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_add_custom_grid").assertExists()

        // Pick OSgrid directly from the wrap-grid tiles.
        val _ = composeRule.onNodeWithTag("login_preset_grid_${Grid.OSGRID.key}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_grid_selector").assertTextContains(Grid.OSGRID.label)

        // Switch to Offline mode -> hides online grid tiles, password, and ToS; shows My World + Browse Offline.
        val _ = composeRule.onNodeWithTag("login_mode_offline").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("login_grid_selector").assertDoesNotExist()
        composeRule.onNodeWithTag("login_password_input").assertDoesNotExist()
        composeRule.onNodeWithTag("login_tos_checkbox").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_display_name_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_enter_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_offline_build_studio_button").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("login_browse_offline_button").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("login_browse_offline_button").assertExists()

        // Switch back to Grid Login -> restores OSgrid as the active online grid.
        val _ = composeRule.onNodeWithTag("login_mode_grid").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_grid_selector").assertTextContains(Grid.OSGRID.label)
        val _ = composeRule.onNodeWithTag("login_password_input").assertExists()
    }

    @Test
    fun topModeToggleRemainsVisibleInLcarsLayoutPack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lcarsPack = LayoutPacks.ALL.first { it.key == "lcars" }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsPack) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_mode_grid").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_mode_offline").assertIsDisplayed()
    }

    @Test
    fun addCustomGridTileOpensAddCustomGridDialogDirectly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_secondary_options_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_add_custom_grid").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("custom_grid_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("custom_grid_cancel").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun savedAccountsDropdownShowsAtMostOneContextualRemoveButtonAndConfirmsRemoval() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val alice = SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Alice Resident")
        val bob = SavedAccountProfile(gridKey = Grid.OSGRID.key, gridLabel = Grid.OSGRID.label, residentName = "Bob Builder")
        val _ = host.prefs.upsertSavedAccount(alice)
        val _ = host.prefs.upsertSavedAccount(bob)
        host.savedAccounts.value = host.prefs.loadSavedAccounts()
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = ""

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // No saved profile matches initially -> no Remove button is shown.
        val _ = composeRule.onNodeWithTag("login_saved_accounts_selector").assertIsDisplayed()
        composeRule.onNodeWithTag("login_remove_account_${alice.gridKey}_${alice.residentName}").assertDoesNotExist()
        composeRule.onNodeWithTag("login_remove_account_${bob.gridKey}_${bob.residentName}").assertDoesNotExist()

        // Open saved profile dropdown and pick Alice -> only Alice's contextual Remove button appears.
        val _ = composeRule.onNodeWithTag("login_saved_accounts_selector").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_saved_account_${alice.gridKey}_${alice.residentName}").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_remove_account_${alice.gridKey}_${alice.residentName}").assertIsDisplayed()
        composeRule.onNodeWithTag("login_remove_account_${bob.gridKey}_${bob.residentName}").assertDoesNotExist()

        // Tapping Remove opens ConfirmDestructiveDialog and removes Alice upon confirmation.
        val _ = composeRule.onNodeWithTag("login_remove_account_${alice.gridKey}_${alice.residentName}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_remove_account_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(bob.residentName), host.savedAccounts.value.map { it.residentName })
        assertEquals(0, composeRule.onAllNodesWithTag("login_remove_account_${alice.gridKey}_${alice.residentName}").fetchSemanticsNodes().size)
    }

    @Test
    fun offlineModeDisplaysSavedOfflineWorldsSeparatelyFromOnlineGrids() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val customWorld = Grid(
            key = "world:custom-island",
            label = "Custom Island",
            loginUrl = "",
            kind = DestinationKind.LINKPOINT_WORLD,
            worldSeed = 777L,
        )
        val _ = host.prefs.addCustomGrid(customWorld)
        host.customGrids.value = host.prefs.loadCustomGrids()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Custom offline world does not appear in Grid Login mode.
        composeRule.onNodeWithTag("login_custom_grid_${customWorld.key}").assertDoesNotExist()

        // Switching to Offline mode displays both My World and the saved offline world.
        val _ = composeRule.onNodeWithTag("login_mode_offline").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_preset_grid_${Grid.MY_WORLD.key}").assertExists()
        val _ = composeRule.onNodeWithTag("login_custom_grid_${customWorld.key}").assertExists().performClick()
        composeRule.waitForIdle()
        assertEquals(customWorld.key, host.prefs.gridKey)
    }

    @Test
    fun pspXmbSilkWaveBackdropFillsOuterRootUnderNonZeroSystemAndImeInsets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(modifier = Modifier.fillMaxSize().testTag("login_psp_xmb_test_root")) {
                    LoginScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView) { "Expected Compose host view to be attached" }
        val density = view.resources.displayMetrics.density
        val statusBarTopPx = 80
        val navBarBottomPx = 64
        val imeBottomPx = 240
        val statusBarTopDp = (statusBarTopPx / density).dp
        val navBarBottomDp = (navBarBottomPx / density).dp
        val imeBottomDp = (imeBottomPx / density).dp
        val toleranceDp = 1.dp

        val baselineScrollBounds = composeRule.onNodeWithTag("login_scroll_container").getUnclippedBoundsInRoot()
        val baselineModeToggleBounds = composeRule.onNodeWithTag("login_mode_grid").getUnclippedBoundsInRoot()

        composeRule.runOnUiThread {
            val systemBarInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBarTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBarBottomPx))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, systemBarInsets)
        }
        composeRule.waitForIdle()

        val systemBarScrollBounds = composeRule.onNodeWithTag("login_scroll_container").getUnclippedBoundsInRoot()
        val systemBarModeToggleBounds = composeRule.onNodeWithTag("login_mode_grid").getUnclippedBoundsInRoot()

        val scrollTopShift = systemBarScrollBounds.top - baselineScrollBounds.top
        val modeToggleTopShift = systemBarModeToggleBounds.top - baselineModeToggleBounds.top
        val navBarBottomShift = baselineScrollBounds.bottom - systemBarScrollBounds.bottom

        assertTrue(
            "Expected login_scroll_container top to shift down by $statusBarTopDp under status bar insets, got $scrollTopShift",
            abs((scrollTopShift - statusBarTopDp).value) <= toleranceDp.value,
        )
        assertTrue(
            "Expected login_mode_grid top to shift down by $statusBarTopDp under status bar insets, got $modeToggleTopShift",
            abs((modeToggleTopShift - statusBarTopDp).value) <= toleranceDp.value,
        )
        assertTrue(
            "Expected login_scroll_container bottom to rise by $navBarBottomDp under navigation bar insets, got $navBarBottomShift",
            abs((navBarBottomShift - navBarBottomDp).value) <= toleranceDp.value,
        )

        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBarTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBarBottomPx))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertIsDisplayed()
        val rootBounds = composeRule.onNodeWithTag("login_psp_xmb_test_root").getUnclippedBoundsInRoot()
        val backdropBounds = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").getUnclippedBoundsInRoot()
        val imeScrollBounds = composeRule.onNodeWithTag("login_scroll_container").getUnclippedBoundsInRoot()
        val modeToggleBounds = composeRule.onNodeWithTag("login_mode_grid").getUnclippedBoundsInRoot()

        val imeAdditionalBottomShift = systemBarScrollBounds.bottom - imeScrollBounds.bottom
        val expectedImeAdditionalShift = imeBottomDp - navBarBottomDp
        val totalImeBottomShift = baselineScrollBounds.bottom - imeScrollBounds.bottom

        assertEquals(rootBounds.left, backdropBounds.left)
        assertEquals(rootBounds.top, backdropBounds.top)
        assertEquals(rootBounds.right, backdropBounds.right)
        assertEquals(rootBounds.bottom, backdropBounds.bottom)
        assertTrue(
            "Expected inset-padded login content (${modeToggleBounds.top}) to sit below full-bleed backdrop top (${backdropBounds.top})",
            modeToggleBounds.top > backdropBounds.top,
        )
        assertTrue(
            "Expected login_scroll_container bottom to rise further by $expectedImeAdditionalShift under IME insets, got $imeAdditionalBottomShift",
            abs((imeAdditionalBottomShift - expectedImeAdditionalShift).value) <= toleranceDp.value,
        )
        assertTrue(
            "Expected login_scroll_container bottom to clear full IME height $imeBottomDp from baseline, got $totalImeBottomShift",
            abs((totalImeBottomShift - imeBottomDp).value) <= toleranceDp.value,
        )
    }

    private fun collectModifierStrings(root: SemanticsNode): List<Pair<String, String>> {
        val visitedLayoutInfos = LinkedHashSet<LayoutInfo>()
        val rootLayoutInfo = root.layoutInfo
        val stack = ArrayDeque<SemanticsNode>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeFirst()
            var current: LayoutInfo? = node.layoutInfo
            while (current != null && visitedLayoutInfos.add(current)) {
                if (current === rootLayoutInfo) break
                current = current.parentInfo
            }
            stack.addAll(node.children)
        }
        return visitedLayoutInfos.flatMap { layoutInfo ->
            layoutInfo.getModifierInfo().map { info ->
                info.modifier.javaClass.simpleName to info.modifier.toString()
            }
        }
    }

    @Test
    fun loginCardShellPreservesCornerMediumAndContentColorAcrossGlassToggles() {
        val palette = Palettes.byKey("stargate_atlantis")
        val frostedPacks = listOf(
            LayoutPacks.ORBITAL,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.POLISHED,
            LayoutPacks.PSP_XMB,
        )
        var activeLayout by mutableStateOf(frostedPacks.first())
        var glassEnabled by mutableStateOf(true)
        var highContrastOverride by mutableStateOf(false)
        var observedContentColor by mutableStateOf(Color.Unspecified)
        var observedInFrostedHost by mutableStateOf(false)
        var expectedCardContentColor by mutableStateOf(Color.Unspecified)
        var expectedGlassContentColor by mutableStateOf(Color.Unspecified)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = activeLayout,
                highContrastOverride = highContrastOverride,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    val layout = LocalLinkpointLayout.current
                    val look = LocalLinkpointLook.current
                    expectedCardContentColor = look.cardContentColor
                    // ThemedSurface calibrates content color against the canonical
                    // frosted card envelope when glass is on and treatment is FROSTED.
                    expectedGlassContentColor = if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
                        resolveFrostedSurfaceTreatment(
                            resolvedContainer = look.cardSurface,
                            isLight = LocalLinkpoint.current.isLight,
                            colorScheme = MaterialTheme.colorScheme,
                            rawContentColor = look.cardContentColor,
                            overlayColor = if (look.paletteOverlayEnabled) {
                                look.paletteOverlayColor
                            } else {
                                Color.Unspecified
                            },
                            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                            overlayBlendMode = look.paletteOverlayBlendMode,
                            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        ).contentColor
                    } else {
                        look.cardContentColor
                    }
                    LoginCardShell(
                        layout = layout,
                        look = look,
                        glassEnabled = glassEnabled,
                        modifier = Modifier.testTag("login_card_shell_glass_toggle"),
                    ) {
                        observedContentColor = LocalContentColor.current
                        observedInFrostedHost = LocalFrostedBackdropHost.current
                        Text("Login Card Body")
                    }
                }
            }
        }

        for (pack in frostedPacks) {
            composeRule.runOnUiThread {
                activeLayout = pack
                glassEnabled = true
                highContrastOverride = false
            }
            composeRule.waitForIdle()

            val frostedNode = composeRule.onNodeWithTag("login_card_shell_glass_toggle").assertIsDisplayed()
            val frostedModifiers = collectModifierStrings(frostedNode.fetchSemanticsNode())
            val liquidGlassShaderEntries = frostedModifiers.filter {
                it.first == "LiquidGlassSurfaceElement"
            }
            assertEquals(
                "Expected single frosted LiquidGlassSurfaceElement on ${pack.key} LoginCardShell when glassEnabled=true, got $frostedModifiers",
                1,
                liquidGlassShaderEntries.size,
            )
            assertFalse(
                "Expected ${pack.key} LoginCardShell not to attach manual ThemedLiquidGlassElement when delegated to ThemedSurface, got $frostedModifiers",
                frostedModifiers.any { it.first == "ThemedLiquidGlassElement" },
            )
            assertTrue(
                "Expected ${pack.key} LoginCardShell shape to preserve cornerMedium ${pack.cornerMedium}, got $frostedModifiers",
                frostedModifiers.any { it.first == "GraphicsLayerElement" && it.second.contains("size = ${pack.cornerMedium}") },
            )
            assertTrue(
                "Expected ${pack.key} LoginCardShell to set LocalFrostedBackdropHost=true when glassEnabled=true",
                observedInFrostedHost,
            )
            assertEquals(
                "Expected ${pack.key} LoginCardShell to provide frosted-calibrated content color when glassEnabled=true",
                expectedGlassContentColor,
                observedContentColor,
            )

            composeRule.runOnUiThread {
                glassEnabled = false
            }
            composeRule.waitForIdle()

            val opaqueNode = composeRule.onNodeWithTag("login_card_shell_glass_toggle").assertIsDisplayed()
            val opaqueModifiers = collectModifierStrings(opaqueNode.fetchSemanticsNode())
            assertFalse(
                "Expected ${pack.key} LoginCardShell not to attach frosted shader or ThemedLiquidGlassElement when glassEnabled=false",
                opaqueModifiers.any {
                    it.first == "ThemedLiquidGlassElement" ||
                        it.first == "LiquidGlassSurfaceElement"
                },
            )
            assertFalse(
                "Expected ${pack.key} LoginCardShell to set LocalFrostedBackdropHost=false when glassEnabled=false",
                observedInFrostedHost,
            )
            assertEquals(
                "Expected ${pack.key} LoginCardShell to keep look.cardContentColor when glassEnabled=false",
                expectedCardContentColor,
                observedContentColor,
            )

            composeRule.runOnUiThread {
                glassEnabled = true
                highContrastOverride = true
            }
            composeRule.waitForIdle()

            val highContrastNode = composeRule.onNodeWithTag("login_card_shell_glass_toggle").assertIsDisplayed()
            val highContrastModifiers = collectModifierStrings(highContrastNode.fetchSemanticsNode())
            assertFalse(
                "Expected ${pack.key} LoginCardShell not to attach frosted shader or ThemedLiquidGlassElement in High Contrast even when glassEnabled=true",
                highContrastModifiers.any {
                    it.first == "ThemedLiquidGlassElement" ||
                        it.first == "LiquidGlassSurfaceElement"
                },
            )
            assertFalse(
                "Expected ${pack.key} LoginCardShell to set LocalFrostedBackdropHost=false in High Contrast even when glassEnabled=true",
                observedInFrostedHost,
            )
            assertEquals(
                "Expected ${pack.key} LoginCardShell to keep look.cardContentColor in High Contrast even when glassEnabled=true",
                expectedCardContentColor,
                observedContentColor,
            )
        }
    }

    private fun readSubtreeTextStyle(root: SemanticsNode, label: String): TextStyle {
        val stack = ArrayDeque<SemanticsNode>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeFirst()
            val action = node.config.getOrElseNullable(SemanticsActions.GetTextLayoutResult) { null }?.action
            if (action != null) {
                val results = mutableListOf<TextLayoutResult>()
                if (action.invoke(results) && results.isNotEmpty()) {
                    return results.first().layoutInput.style
                }
            }
            stack.addAll(node.children)
        }
        throw AssertionError("Expected TextLayoutResult in subtree of $label")
    }

    private fun extractSolidBorderColors(root: SemanticsNode): List<Color> {
        val colors = mutableListOf<Color>()
        for (info in root.layoutInfo.getModifierInfo()) {
            val modifier = info.modifier
            if (!modifier.javaClass.name.contains("BorderModifier")) continue
            val brushField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("brush") }.getOrNull() }
                .firstOrNull()
            val brush = brushField?.let { field ->
                field.isAccessible = true
                field.get(modifier)
            }
            if (brush is SolidColor) {
                colors.add(brush.value)
            }
        }
        return colors
    }

    @Test
    fun polishedLoginHeaderPillDelegatesFrostedColorsAcrossGlassToggles() {
        val palette = Palettes.byKey("stargate_atlantis")
        var glassEnabled by mutableStateOf(true)
        var insideCardShell by mutableStateOf(true)
        var expectedLiquidGlassForeground by mutableStateOf(Color.Unspecified)
        var expectedStandaloneFrostedTextColor by mutableStateOf(Color.Unspecified)
        var expectedOpaqueHeaderForeground by mutableStateOf(Color.Unspecified)
        var expectedNestedFrostedBorderColor by mutableStateOf(Color.Unspecified)
        var expectedOpaqueBorderColor by mutableStateOf(Color.Unspecified)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.POLISHED) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    val layout = LocalLinkpointLayout.current
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    expectedLiquidGlassForeground = look.liquidGlassForeground
                    expectedOpaqueHeaderForeground = look.headerForeground
                    val (_, nestedFrostedPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = look.headerBackground,
                        contentColor = null,
                        borderColor = null,
                        inFrostedHost = true,
                    )
                    expectedNestedFrostedBorderColor =
                        (nestedFrostedPolicy.surfaceBorder?.brush as? SolidColor)?.value ?: Color.Unspecified
                    val (_, standaloneFrostedPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = look.headerBackground,
                        contentColor = null,
                        borderColor = null,
                        inFrostedHost = false,
                    )
                    expectedStandaloneFrostedTextColor = resolveFrostedSurfaceTreatment(
                        resolvedContainer = look.headerBackground,
                        isLight = lp.isLight,
                        colorScheme = cs,
                        frostedRimBorderColor = standaloneFrostedPolicy.frostedRimBorderColor,
                        rawContentColor = look.liquidGlassForeground,
                        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                    ).contentColor
                    val (_, opaquePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = look.headerBackground,
                        contentColor = look.headerForeground,
                        borderColor = look.headerDividerColor,
                        inFrostedHost = false,
                    )
                    expectedOpaqueBorderColor =
                        (opaquePolicy.surfaceBorder?.brush as? SolidColor)?.value ?: Color.Unspecified

                    if (insideCardShell) {
                        LoginCardShell(
                            layout = layout,
                            look = look,
                            glassEnabled = glassEnabled,
                        ) {
                            LoginBrandHeader(brandHeader = "Linkpoint")
                        }
                    } else {
                        Column {
                            LoginBrandHeader(brandHeader = "Linkpoint")
                        }
                    }
                }
            }
        }

        // 1. Inside LoginCardShell (nested frosted host) with glass enabled -> liquidGlassForeground + translucent frosted rim.
        composeRule.waitForIdle()
        val nestedFrostedNode = composeRule.onNodeWithTag("login_header_polished").assertIsDisplayed().fetchSemanticsNode()
        assertEquals(
            "Expected nested POLISHED login pill to use frosted LocalContentColor when glassEnabled=true",
            expectedLiquidGlassForeground,
            readSubtreeTextStyle(nestedFrostedNode, "login_header_polished (nested frosted)").color,
        )
        assertEquals(
            "Expected nested POLISHED login pill to use defaultFrostedRimBorderColor when glassEnabled=true",
            listOf(expectedNestedFrostedBorderColor),
            extractSolidBorderColors(nestedFrostedNode),
        )

        // 2. Inside LoginCardShell with glass disabled -> opaque look.headerForeground + look.headerDividerColor border.
        composeRule.runOnUiThread {
            glassEnabled = false
        }
        composeRule.waitForIdle()
        val nestedOpaqueNode = composeRule.onNodeWithTag("login_header_polished").assertIsDisplayed().fetchSemanticsNode()
        assertEquals(
            "Expected nested POLISHED login pill to restore look.headerForeground when glassEnabled=false",
            expectedOpaqueHeaderForeground,
            readSubtreeTextStyle(nestedOpaqueNode, "login_header_polished (nested opaque)").color,
        )
        assertEquals(
            "Expected nested POLISHED login pill to restore look.headerDividerColor border when glassEnabled=false",
            listOf(expectedOpaqueBorderColor),
            extractSolidBorderColors(nestedOpaqueNode),
        )

        // 3. Standalone (becomesFrostedHost = true) with glass enabled -> frostedSurfaceSpec.contentColor + shader rim (no solid BorderModifier).
        composeRule.runOnUiThread {
            insideCardShell = false
            glassEnabled = true
        }
        composeRule.waitForIdle()
        val standaloneFrostedNode = composeRule.onNodeWithTag("login_header_polished").assertIsDisplayed().fetchSemanticsNode()
        assertEquals(
            "Expected standalone POLISHED login pill to use frostedSurfaceSpec.contentColor when glassEnabled=true",
            expectedStandaloneFrostedTextColor,
            readSubtreeTextStyle(standaloneFrostedNode, "login_header_polished (standalone frosted)").color,
        )
        assertTrue(
            "Expected standalone POLISHED login pill to delegate rim to frosted shader without a solid BorderModifier",
            extractSolidBorderColors(standaloneFrostedNode).isEmpty(),
        )

        // 4. Standalone with glass disabled -> opaque look.headerForeground + look.headerDividerColor border.
        composeRule.runOnUiThread {
            glassEnabled = false
        }
        composeRule.waitForIdle()
        val standaloneOpaqueNode = composeRule.onNodeWithTag("login_header_polished").assertIsDisplayed().fetchSemanticsNode()
        assertEquals(
            "Expected standalone POLISHED login pill to restore look.headerForeground when glassEnabled=false",
            expectedOpaqueHeaderForeground,
            readSubtreeTextStyle(standaloneOpaqueNode, "login_header_polished (standalone opaque)").color,
        )
        assertEquals(
            "Expected standalone POLISHED login pill to restore look.headerDividerColor border when glassEnabled=false",
            listOf(expectedOpaqueBorderColor),
            extractSolidBorderColors(standaloneOpaqueNode),
        )
    }
}
