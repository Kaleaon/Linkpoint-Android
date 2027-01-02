package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.layout.ModifierInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.icons.filled.Tune
import app.linkpoint.viewer.theme.resolveCardShadowElevation
import app.linkpoint.viewer.theme.supportsGlassEffects
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.DesktopMenuBarTrigger
import app.linkpoint.viewer.ui.components.DesktopStatusActionButton
import app.linkpoint.viewer.ui.components.DesktopTaskbarToggleButton
import app.linkpoint.viewer.ui.components.DesktopTaskbarWindowPill
import app.linkpoint.viewer.ui.components.ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.resolveHudSurfaceOverrideCornerRadii
import app.linkpoint.viewer.ui.components.resolveRoundedTactileBevelPalette
import app.linkpoint.viewer.ui.components.resolveRoundedTactileBevelRimColor
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceBackdropPolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceUniformCornerRadius
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SkeuomorphHudAndHubChromeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testApp(): TestLinkpointApp = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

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

    private fun modifierInfoForTag(tag: String): List<ModifierInfo> = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo.getModifierInfo()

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
    fun roundedTactileBevelElementAndPaletteResolveDistinctRaisedRecessedAndDisabledStates() {
        val elements = mutableListOf<Modifier.Element>()
        Modifier.roundedTactileBevel(
            cornerRadius = 12.dp,
            raised = true,
            drawRim = false,
            enabled = true,
        ).foldIn(Unit) { _, element ->
            elements += element
        }
        assertEquals(1, elements.size)
        assertTrue(
            "Rounded Skeuomorph chrome must not install rectangular Bevel3DFrameElement",
            elements.none { it is Bevel3DFrameElement },
        )
        val bevel = elements.single() as RoundedTactileBevelElement
        assertEquals(12.dp, bevel.cornerRadius)
        assertEquals(12.dp, bevel.bottomCornerRadius)
        assertTrue(bevel.raised)
        assertFalse(bevel.drawRim)
        assertTrue(bevel.enabled)

        val disabledElements = mutableListOf<Modifier.Element>()
        Modifier.roundedTactileBevel(
            cornerRadius = 12.dp,
            raised = false,
            drawRim = false,
            enabled = false,
        ).foldIn(Unit) { _, element ->
            disabledElements += element
        }
        val disabledBevel = disabledElements.single() as RoundedTactileBevelElement
        assertFalse(disabledBevel.raised)
        assertFalse(disabledBevel.enabled)

        for (palette in listOf(lightPalette(), darkPalette())) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
            val highlight = if (extra.isLight) cs.surfaceContainerLowest else extra.specularHighlight

            val raised = resolveRoundedTactileBevelPalette(
                isLight = extra.isLight,
                highlight = highlight,
                shadow = cs.scrim,
                raised = true,
                enabled = true,
            )
            val recessed = resolveRoundedTactileBevelPalette(
                isLight = extra.isLight,
                highlight = highlight,
                shadow = cs.scrim,
                raised = false,
                enabled = true,
            )
            val disabled = resolveRoundedTactileBevelPalette(
                isLight = extra.isLight,
                highlight = highlight,
                shadow = cs.scrim,
                raised = true,
                enabled = false,
            )

            assertNotEquals("Raised top and bottom arcs must differ (${palette.key})", raised.topArc, raised.bottomArc)
            assertNotEquals("Raised and recessed top sheen must invert (${palette.key})", raised.topSheen, recessed.topSheen)
            assertNotEquals("Raised and recessed top arc must invert (${palette.key})", raised.topArc, recessed.topArc)
            assertEquals(
                "Disabled top arc alpha must scale by 0.38f (${palette.key})",
                raised.topArc.alpha * 0.38f,
                disabled.topArc.alpha,
                0.005f,
            )
            assertEquals(
                "Disabled bottom arc alpha must scale by 0.38f (${palette.key})",
                raised.bottomArc.alpha * 0.38f,
                disabled.bottomArc.alpha,
                0.005f,
            )
            assertEquals(
                "Disabled top sheen alpha must scale by 0.38f (${palette.key})",
                raised.topSheen.alpha * 0.38f,
                disabled.topSheen.alpha,
                0.005f,
            )
            assertEquals(
                "Disabled bottom sheen alpha must scale by 0.38f (${palette.key})",
                raised.bottomSheen.alpha * 0.38f,
                disabled.bottomSheen.alpha,
                0.005f,
            )

            val highContrastPalette = resolveRoundedTactileBevelPalette(
                isLight = extra.isLight,
                highlight = highlight,
                shadow = cs.scrim,
                raised = true,
                enabled = true,
                highContrast = true,
            )
            assertEquals("HC top arc must suppress alpha to 0f (${palette.key})", 0f, highContrastPalette.topArc.alpha, 0.0001f)
            assertEquals("HC bottom arc must suppress alpha to 0f (${palette.key})", 0f, highContrastPalette.bottomArc.alpha, 0.0001f)

            val standardRim = resolveRoundedTactileBevelRimColor(
                rimColor = null,
                outlineVariant = cs.outlineVariant,
                surfaceContainerHigh = cs.surfaceContainerHigh,
                enabled = true,
                highContrast = false,
            )
            val highContrastRim = resolveRoundedTactileBevelRimColor(
                rimColor = null,
                outlineVariant = cs.outlineVariant,
                surfaceContainerHigh = cs.surfaceContainerHigh,
                enabled = true,
                highContrast = true,
            )
            val disabledStandardRim = resolveRoundedTactileBevelRimColor(
                rimColor = null,
                outlineVariant = cs.outlineVariant,
                surfaceContainerHigh = cs.surfaceContainerHigh,
                enabled = false,
                highContrast = false,
            )
            val disabledHighContrastRim = resolveRoundedTactileBevelRimColor(
                rimColor = null,
                outlineVariant = cs.outlineVariant,
                surfaceContainerHigh = cs.surfaceContainerHigh,
                enabled = false,
                highContrast = true,
            )

            assertTrue(
                "Standard enabled rim must reach 3.0:1 against surfaceContainerHigh (${palette.key})",
                ColorContrast.contrastRatio(standardRim, cs.surfaceContainerHigh) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "High-Contrast enabled rim must reach 4.5:1 against surfaceContainerHigh (${palette.key})",
                ColorContrast.contrastRatio(highContrastRim, cs.surfaceContainerHigh) >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            )
            assertEquals(
                "Disabled standard rim alpha must scale by 0.38f (${palette.key})",
                standardRim.alpha * ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE,
                disabledStandardRim.alpha,
                0.005f,
            )
            assertEquals(
                "Disabled high-contrast rim alpha must scale by 0.65f (${palette.key})",
                highContrastRim.alpha * ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA,
                disabledHighContrastRim.alpha,
                0.005f,
            )

            for (customRim in listOf(cs.outlineVariant, cs.primary, cs.error)) {
                val customHighContrastRim = resolveRoundedTactileBevelRimColor(
                    rimColor = customRim,
                    outlineVariant = cs.outlineVariant,
                    surfaceContainerHigh = cs.surfaceContainerHigh,
                    enabled = true,
                    highContrast = true,
                )
                val disabledCustomHighContrastRim = resolveRoundedTactileBevelRimColor(
                    rimColor = customRim,
                    outlineVariant = cs.outlineVariant,
                    surfaceContainerHigh = cs.surfaceContainerHigh,
                    enabled = false,
                    highContrast = true,
                )
                assertTrue(
                    "High-Contrast custom rim must reach 4.5:1 against surfaceContainerHigh (${palette.key})",
                    ColorContrast.contrastRatio(customHighContrastRim, cs.surfaceContainerHigh) >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
                assertEquals(
                    "Disabled high-contrast custom rim alpha must scale by 0.65f (${palette.key})",
                    customHighContrastRim.alpha * ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA,
                    disabledCustomHighContrastRim.alpha,
                    0.005f,
                )
            }
        }
    }

    @Test
    fun worldChatBarSurfaceConfigUsesOpaqueTactileSurfaceAndDisablesGlassShadersForSkeuomorph() {
        for (palette in listOf(lightPalette(), darkPalette())) {
            val pack = LayoutPacks.SKEUOMORPH
            val cs = buildLinkpointColorScheme(palette, pack)
            val look = LookResolver.resolve(pack, cs, buildLinkpointExtraColors(palette, pack))

            assertFalse("Skeuomorph must not advertise glass shader support", pack.navChrome.supportsGlassEffects())
            assertTrue("Skeuomorph cardElevation must be positive", look.cardElevation > 0.dp)
            assertEquals(PreviewCardChrome.SKEUOMORPH_TACTILE, look.previewCardChrome)

            val unfocused = resolveWorldChatBarSurfaceConfig(
                navChrome = NavChrome.SKEUOMORPH,
                look = look,
                inputFocused = false,
                glassEnabled = true,
            )
            assertEquals(look.inputShape, unfocused.shape)
            assertEquals(look.panelSurface, unfocused.containerColor)
            assertTrue(
                "Skeuomorph container alpha must remain high-opacity tactile surface, got ${unfocused.containerColor.alpha}",
                unfocused.containerColor.alpha >= 0.95f,
            )
            assertNotNull(unfocused.border)
            assertEquals(
                look.borderStroke(color = look.controlBorder, width = look.controlBorderWidth.coerceAtLeast(1.dp)),
                unfocused.border,
            )

            val focused = resolveWorldChatBarSurfaceConfig(
                navChrome = NavChrome.SKEUOMORPH,
                look = look,
                inputFocused = true,
                glassEnabled = true,
            )
            assertEquals(
                look.borderStroke(color = look.inputFocusedBorder, width = look.controlBorderWidth.coerceAtLeast(1.dp)),
                focused.border,
            )

            val policy = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = look.surfaceTreatment,
                colorScheme = cs,
                glassEnabled = true,
                resolvedContainerColor = unfocused.containerColor,
                defaultBorder = look.panelBorder,
                callerBorder = unfocused.border,
                useDefaultBorder = false,
                tonalElevation = look.cardElevation,
                shadowElevation = look.cardElevation,
            )
            assertFalse("Skeuomorph must never enable backdrop blur shaders", policy.useShaderBackdrop)
            assertEquals(look.cardElevation, policy.tonalElevation)
            assertEquals(look.cardElevation, policy.shadowElevation)
        }
    }

    @Test
    fun themedHudChipRendersSkeuomorphRaisedRecessedAndDisabledStatesAcrossLightAndDark() {
        var useLight by mutableStateOf(true)
        var chipSelected by mutableStateOf(false)
        var clicks by mutableIntStateOf(0)
        var disabledClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = LayoutPacks.SKEUOMORPH) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedHudChip(
                        label = "Fly",
                        selected = chipSelected,
                        onClick = {
                            clicks += 1
                            chipSelected = !chipSelected
                        },
                        modifier = Modifier.testTag("skeuo_hud_chip_stateful"),
                    )
                    ThemedHudChip(
                        label = "Disabled",
                        enabled = false,
                        onClick = { disabledClicks += 1 },
                        modifier = Modifier.testTag("skeuo_hud_chip_disabled"),
                    )
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                useLight = light
                chipSelected = false
            }
            composeRule.waitForIdle()

            val statefulNode = composeRule.onNodeWithTag("skeuo_hud_chip_stateful")
            val _ = statefulNode.assertExists().assertIsDisplayed()
            val statefulModifiers = modifierInfoForTag("skeuo_hud_chip_stateful")
            assertEquals(
                "ThemedHudChip must retain its single Modifier.shadow (light=$light)",
                1,
                statefulModifiers.count { it.isNonZeroShadowModifier() },
            )
            val statefulBevel = statefulModifiers.map { it.modifier }.filterIsInstance<RoundedTactileBevelElement>().single()
            assertTrue("Unselected HUD chip bevel must be raised (light=$light)", statefulBevel.raised)
            assertTrue("Enabled HUD chip bevel must be enabled (light=$light)", statefulBevel.enabled)
            val bounds = statefulNode.getBoundsInRoot()
            assertTrue("HUD chip width must be positive (light=$light)", bounds.width > 0.dp)
            assertTrue("HUD chip must preserve >= 48.dp touch target (light=$light), got ${bounds.height}", bounds.height >= 48.dp)

            val beforeClicks = clicks
            val _ = statefulNode.performClick()
            composeRule.waitForIdle()
            assertEquals("HUD chip click must toggle state (light=$light)", beforeClicks + 1, clicks)
            assertTrue("HUD chip must transition to active/recessed state (light=$light)", chipSelected)
            val activeBevel = modifierInfoForTag("skeuo_hud_chip_stateful")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("Selected HUD chip bevel must be recessed (light=$light)", activeBevel.raised)

            val disabledNode = composeRule.onNodeWithTag("skeuo_hud_chip_disabled")
            val _ = disabledNode.assertExists().assertIsDisplayed()
            val disabledBevel = modifierInfoForTag("skeuo_hud_chip_disabled")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("Disabled HUD chip bevel must propagate enabled=false (light=$light)", disabledBevel.enabled)
            val _ = disabledNode.performClick()
            composeRule.waitForIdle()
            assertEquals("Disabled HUD chip must not fire clicks (light=$light)", 0, disabledClicks)
        }
    }

    @Test
    fun moreScreenRendersSkeuomorphProfileQuickTilesAndSectionCardsWithoutOverflow() {
        val app = testApp()
        var useLight by mutableStateOf(true)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = LayoutPacks.SKEUOMORPH) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = app.host)
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                useLight = light
                app.host.setLayout(LayoutPacks.SKEUOMORPH.key)
                app.host.setPalette((if (light) lightPalette() else darkPalette()).key)
            }
            composeRule.waitForIdle()

            val listNode = composeRule.onNodeWithTag("more_menu_list")
            val _ = listNode.assertExists()
            val listBounds = listNode.getBoundsInRoot()
            assertTrue("List width must be positive (light=$light)", listBounds.width > 0.dp)

            val profileNode = composeRule.onNodeWithTag("more_item_my_profile")
            val _ = profileNode.assertExists().assertIsDisplayed()
            val profileModifiers = modifierInfoForTag("more_item_my_profile")
            assertEquals(
                "Skeuomorph profile card must render a single shadow without stacking Modifier.shadow (light=$light)",
                1,
                profileModifiers.count { it.isNonZeroShadowModifier() },
            )
            val profileBevel = profileModifiers.map { it.modifier }.filterIsInstance<RoundedTactileBevelElement>().single()
            assertFalse("Bordered profile card must not draw a duplicate bevel rim (light=$light)", profileBevel.drawRim)
            val profileBounds = profileNode.getBoundsInRoot()
            assertTrue("Profile card height must be >= 48.dp (light=$light)", profileBounds.height >= 48.dp)
            assertTrue(
                "Profile card must not overflow list bounds (light=$light)",
                profileBounds.right <= listBounds.right + 1.dp,
            )

            val quickTileNode = composeRule.onNodeWithTag("more_item_outfits")
            val _ = quickTileNode.assertExists().assertIsDisplayed()
            val quickTileModifiers = modifierInfoForTag("more_item_outfits")
            assertEquals(
                "Skeuomorph quick tile must render a single shadow without stacking Modifier.shadow (light=$light)",
                1,
                quickTileModifiers.count { it.isNonZeroShadowModifier() },
            )
            val quickTileBevel = quickTileModifiers.map { it.modifier }.filterIsInstance<RoundedTactileBevelElement>().single()
            assertFalse("Bordered quick tile must not draw a duplicate bevel rim (light=$light)", quickTileBevel.drawRim)

            val sectionGrid = composeRule.onNodeWithTag("more_section_grid_world_and_assets")
            val _ = sectionGrid.assertExists().assertIsDisplayed()
            val tilesBounds = sectionGrid.getBoundsInRoot()
            assertTrue("Section tile grid height must be positive (light=$light)", tilesBounds.height > 0.dp)
            assertTrue(
                "Section tile grid must not overflow list bounds (light=$light)",
                tilesBounds.right <= listBounds.right + 1.dp,
            )

            val sectionCard = composeRule.onNodeWithTag("more_section_card_world_and_assets")
            val _ = sectionCard.assertExists().assertIsDisplayed()
            val sectionModifiers = modifierInfoForTag("more_section_card_world_and_assets")
            assertEquals(
                "Skeuomorph section card must render a single shadow (light=$light)",
                1,
                sectionModifiers.count { it.isNonZeroShadowModifier() },
            )
            val sectionBevel = sectionModifiers.map { it.modifier }.filterIsInstance<RoundedTactileBevelElement>().single()
            assertFalse("Bordered section card must not draw a duplicate bevel rim (light=$light)", sectionBevel.drawRim)
            val sectionBounds = sectionCard.getBoundsInRoot()
            assertTrue("Section card width must be positive (light=$light)", sectionBounds.width > 0.dp)
            assertTrue(
                "Section card must not overflow list bounds (light=$light)",
                sectionBounds.right <= listBounds.right + 1.dp,
            )
        }
    }

    @Test
    fun worldChatBarAndNearbyChatToastPillsRenderUnderSkeuomorphAcrossLightAndDark() {
        val app = testApp()
        var useLight by mutableStateOf(true)
        var toastTaps by mutableIntStateOf(0)
        val toastEntry = ChatEntry(
            id = 42L,
            timestampMs = 1_700_000_000_000L,
            kind = ChatKind.LOCAL,
            fromId = null,
            fromName = "Resident",
            text = "Testing tactile Skeuomorph toast pill",
        )
        val activeToasts = listOf(NearbyChatToastItem(entry = toastEntry, expiresAtMs = 1_700_000_010_000L))

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = LayoutPacks.SKEUOMORPH) {
                val look = LocalLinkpointLook.current
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NearbyChatOverlayStrip(
                        toasts = activeToasts,
                        translationStates = emptyMap(),
                        privacyShieldActive = false,
                        shape = look.feedShape,
                        onTapToast = { toastTaps += 1 },
                    )
                    WorldChatBar(
                        host = app.host,
                        focusRequester = remember { FocusRequester() },
                        onOpenFullChat = {},
                    )
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                useLight = light
            }
            composeRule.waitForIdle()

            val chatBarNode = composeRule.onNodeWithTag("world_chat_bar")
            val _ = chatBarNode.assertExists().assertIsDisplayed()
            val chatBarBounds = chatBarNode.getBoundsInRoot()
            assertTrue("WorldChatBar height must be >= 48.dp (light=$light)", chatBarBounds.height >= 48.dp)

            val toastNode = composeRule.onNodeWithTag("world_chat_toast_item_42")
            val _ = toastNode.assertExists().assertIsDisplayed()
            val toastModifiers = modifierInfoForTag("world_chat_toast_item_42")
            assertEquals(
                "Skeuomorph chat toast pill must render a single shadow without stacking Modifier.shadow (light=$light)",
                1,
                toastModifiers.count { it.isNonZeroShadowModifier() },
            )
            val toastBevel = toastModifiers.map { it.modifier }.filterIsInstance<RoundedTactileBevelElement>().single()
            assertFalse("Bordered chat toast pill must not draw a duplicate bevel rim (light=$light)", toastBevel.drawRim)
            val toastBounds = toastNode.getBoundsInRoot()
            assertTrue("Toast pill height must be >= 48.dp (light=$light)", toastBounds.height >= 48.dp)

            val beforeTaps = toastTaps
            val _ = toastNode.performClick()
            composeRule.waitForIdle()
            assertEquals("Toast pill click must open history callback (light=$light)", beforeTaps + 1, toastTaps)
        }
    }

    @Test
    fun nonSkeuomorphPacksRetainHudChipAndMoreScreenRendering() {
        val app = testApp()
        val packs = listOf(LayoutPacks.POLISHED, LayoutPacks.WIN95, LayoutPacks.LIQUID_GLASS)
        var activePack by mutableStateOf(packs.first())

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = activePack) {
                Column(modifier = Modifier.fillMaxSize()) {
                    ThemedHudChip(
                        label = "Radar",
                        active = true,
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = {},
                        modifier = Modifier.testTag("regression_hud_chip"),
                    )
                    Box(Modifier.weight(1f)) {
                        MoreScreen(host = app.host)
                    }
                }
            }
        }

        for (pack in packs) {
            composeRule.runOnUiThread {
                activePack = pack
                app.host.setLayout(pack.key)
            }
            composeRule.waitForIdle()

            val chipNode = composeRule.onNodeWithTag("regression_hud_chip")
            val _ = chipNode.assertExists().assertIsDisplayed()
            assertTrue("Chip height >= 48.dp for ${pack.key}", chipNode.getBoundsInRoot().height >= 48.dp)
            val _ = composeRule.onNodeWithTag("more_item_my_profile").assertExists().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("more_section_card_world_and_assets").assertExists().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("more_item_outfits").assertExists().assertIsDisplayed()
        }
    }

    @Test
    fun themedHudSurfaceAndChipPropagateShapeOverrideRadiiToRoundedTactileBevelAndPreserveSharpBevels() {
        assertNull(resolveHudSurfaceOverrideCornerRadii(null))
        assertEquals(SurfaceCornerRadii.Zero, resolveHudSurfaceOverrideCornerRadii(RectangleShape))
        assertEquals(SurfaceCornerRadii.all(10.dp), resolveHudSurfaceOverrideCornerRadii(RoundedCornerShape(10.dp)))

        var activePack by mutableStateOf(LayoutPacks.SKEUOMORPH)
        var surfaceShapeOverride by mutableStateOf<Shape?>(RoundedCornerShape(10.dp))
        var chipShapeOverride by mutableStateOf<Shape?>(RoundedCornerShape(8.dp))

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = activePack) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedHudSurface(
                        shapeOverride = surfaceShapeOverride,
                        modifier = Modifier.testTag("bevel_override_surface"),
                    ) {
                        Text("HUD Surface")
                    }
                    ThemedHudChip(
                        label = "Cam HUD",
                        onClick = {},
                        shape = chipShapeOverride,
                        modifier = Modifier.testTag("bevel_override_chip"),
                    )
                }
            }
        }

        // 1. Skeuomorph with rounded shape overrides (10.dp surface, 8.dp chip)
        composeRule.waitForIdle()
        val surfaceBevel10 = modifierInfoForTag("bevel_override_surface")
            .map { it.modifier }
            .filterIsInstance<RoundedTactileBevelElement>()
            .single()
        assertEquals(10.dp, surfaceBevel10.cornerRadius)
        assertEquals(SurfaceCornerRadii.all(10.dp), surfaceBevel10.cornerRadii)

        val chipBevel8 = modifierInfoForTag("bevel_override_chip")
            .map { it.modifier }
            .filterIsInstance<RoundedTactileBevelElement>()
            .single()
        assertEquals(8.dp, chipBevel8.cornerRadius)
        assertEquals(SurfaceCornerRadii.all(8.dp), chipBevel8.cornerRadii)

        // 2. Skeuomorph with RectangleShape override -> SurfaceCornerRadii.Zero (not pack.cornerLarge / 999.dp)
        composeRule.runOnUiThread {
            surfaceShapeOverride = RectangleShape
            chipShapeOverride = RectangleShape
        }
        composeRule.waitForIdle()
        val surfaceBevelZero = modifierInfoForTag("bevel_override_surface")
            .map { it.modifier }
            .filterIsInstance<RoundedTactileBevelElement>()
            .single()
        assertEquals(0.dp, surfaceBevelZero.cornerRadius)
        assertEquals(SurfaceCornerRadii.Zero, surfaceBevelZero.cornerRadii)

        val chipBevelZero = modifierInfoForTag("bevel_override_chip")
            .map { it.modifier }
            .filterIsInstance<RoundedTactileBevelElement>()
            .single()
        assertEquals(0.dp, chipBevelZero.cornerRadius)
        assertEquals(SurfaceCornerRadii.Zero, chipBevelZero.cornerRadii)

        // 3. Skeuomorph with null shapeOverride -> preserves default pack.cornerLarge fallback and null cornerRadii
        composeRule.runOnUiThread {
            surfaceShapeOverride = null
        }
        composeRule.waitForIdle()
        val surfaceBevelDefault = modifierInfoForTag("bevel_override_surface")
            .map { it.modifier }
            .filterIsInstance<RoundedTactileBevelElement>()
            .single()
        assertEquals(LayoutPacks.SKEUOMORPH.cornerLarge, surfaceBevelDefault.cornerRadius)
        assertNull(surfaceBevelDefault.cornerRadii)

        // 4. WIN95 and WINAMP keep sharp Bevel3DFrameElement without RoundedTactileBevelElement
        for (sharpPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            composeRule.runOnUiThread {
                activePack = sharpPack
                surfaceShapeOverride = RectangleShape
                chipShapeOverride = RectangleShape
            }
            composeRule.waitForIdle()
            val sharpSurfaceModifiers = modifierInfoForTag("bevel_override_surface").map { it.modifier }
            assertTrue(
                "${sharpPack.key} ThemedHudSurface must install Bevel3DFrameElement",
                sharpSurfaceModifiers.any { it is Bevel3DFrameElement },
            )
            assertTrue(
                "${sharpPack.key} ThemedHudSurface must not install RoundedTactileBevelElement",
                sharpSurfaceModifiers.none { it is RoundedTactileBevelElement },
            )
            val sharpChipModifiers = modifierInfoForTag("bevel_override_chip").map { it.modifier }
            assertTrue(
                "${sharpPack.key} ThemedHudChip must not install RoundedTactileBevelElement",
                sharpChipModifiers.none { it is RoundedTactileBevelElement },
            )
        }
    }

    @Test
    fun themedHudIconButtonSuppressesDuplicateBevelRimAndDepressesWhenActiveUnderSkeuomorph() {
        var useLight by mutableStateOf(true)
        var hudActive by mutableStateOf(false)
        var alwaysRun by mutableStateOf(false)
        var clicks by mutableIntStateOf(0)
        var disabledClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = LayoutPacks.SKEUOMORPH) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedHudIconButton(
                        onClick = {
                            clicks += 1
                            hudActive = !hudActive
                        },
                        active = hudActive,
                        modifier = Modifier.testTag("skeuo_hud_icon_stateful"),
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = "Controls")
                    }
                    ThemedHudIconButton(
                        onClick = {},
                        recessed = true,
                        modifier = Modifier.testTag("skeuo_hud_icon_recessed"),
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = "Recessed")
                    }
                    ThemedHudIconButton(
                        onClick = { disabledClicks += 1 },
                        enabled = false,
                        modifier = Modifier.testTag("skeuo_hud_icon_disabled"),
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = "Disabled")
                    }
                    AlwaysRunToggleButton(
                        alwaysRun = alwaysRun,
                        onToggle = { alwaysRun = !alwaysRun },
                    )
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                useLight = light
                hudActive = false
                alwaysRun = false
            }
            composeRule.waitForIdle()

            val statefulNode = composeRule.onNodeWithTag("skeuo_hud_icon_stateful")
            val _ = statefulNode.assertExists().assertIsDisplayed()
            val idleBevel = modifierInfoForTag("skeuo_hud_icon_stateful")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("Bordered ThemedHudIconButton must suppress duplicate bevel rim (light=$light)", idleBevel.drawRim)
            assertTrue("Inactive ThemedHudIconButton must be raised (light=$light)", idleBevel.raised)
            assertTrue("Enabled ThemedHudIconButton must propagate enabled=true (light=$light)", idleBevel.enabled)

            val beforeClicks = clicks
            val _ = statefulNode.performClick()
            composeRule.waitForIdle()
            assertEquals("HUD icon button click must toggle state (light=$light)", beforeClicks + 1, clicks)
            assertTrue("HUD icon button must become active (light=$light)", hudActive)
            val activeBevel = modifierInfoForTag("skeuo_hud_icon_stateful")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("Active ThemedHudIconButton must suppress duplicate bevel rim (light=$light)", activeBevel.drawRim)
            assertFalse("Active ThemedHudIconButton must depress (raised=false) (light=$light)", activeBevel.raised)
            assertTrue("Active ThemedHudIconButton must propagate enabled=true (light=$light)", activeBevel.enabled)

            val recessedBevel = modifierInfoForTag("skeuo_hud_icon_recessed")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("Recessed ThemedHudIconButton must suppress duplicate bevel rim (light=$light)", recessedBevel.drawRim)

            val disabledNode = composeRule.onNodeWithTag("skeuo_hud_icon_disabled")
            val _ = disabledNode.assertExists().assertIsDisplayed()
            val disabledBevel = modifierInfoForTag("skeuo_hud_icon_disabled")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("Disabled ThemedHudIconButton must suppress duplicate bevel rim (light=$light)", disabledBevel.drawRim)
            assertFalse("Disabled ThemedHudIconButton must propagate enabled=false (light=$light)", disabledBevel.enabled)
            val _ = disabledNode.performClick()
            composeRule.waitForIdle()
            assertEquals("Disabled ThemedHudIconButton must not fire clicks (light=$light)", 0, disabledClicks)

            val runNode = composeRule.onNodeWithTag("world_always_run_toggle")
            val _ = runNode.assertExists().assertIsDisplayed()
            val runIdleBevel = modifierInfoForTag("world_always_run_toggle")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("AlwaysRunToggleButton must suppress duplicate bevel rim (light=$light)", runIdleBevel.drawRim)
            assertTrue("Inactive AlwaysRunToggleButton must be raised (light=$light)", runIdleBevel.raised)

            val _ = runNode.performClick()
            composeRule.waitForIdle()
            assertTrue("Clicking AlwaysRunToggleButton toggles alwaysRun (light=$light)", alwaysRun)
            val runActiveBevel = modifierInfoForTag("world_always_run_toggle")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("Active AlwaysRunToggleButton must suppress duplicate bevel rim (light=$light)", runActiveBevel.drawRim)
            assertFalse("Active AlwaysRunToggleButton must depress (raised=false) (light=$light)", runActiveBevel.raised)
        }
    }

    @Test
    fun liveDesignPreviewCardRendersRaisedRoundedTactileBevelAndSingleShadowForSkeuomorphAcrossLightAndDark() {
        var useLight by mutableStateOf(true)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = LayoutPacks.SKEUOMORPH) {
                LiveDesignPreviewCard(
                    activeLayout = LayoutPacks.SKEUOMORPH,
                    activePalette = palette,
                    crtEffectsEnabled = false,
                    glassEffectsEnabled = true,
                )
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                useLight = light
            }
            composeRule.waitForIdle()

            val previewNode = composeRule.onNodeWithTag("appearance_live_preview_card")
            val _ = previewNode.assertExists().assertIsDisplayed()
            val previewModifiers = modifierInfoForTag("appearance_live_preview_card")
            val bevelElements = previewModifiers.map { it.modifier }.filterIsInstance<RoundedTactileBevelElement>()
            assertEquals(
                "Skeuomorph live preview card must install one RoundedTactileBevelElement (light=$light)",
                1,
                bevelElements.size,
            )
            val bevel = bevelElements.single()
            assertTrue("Skeuomorph live preview card bevel must be raised (light=$light)", bevel.raised)
            assertEquals(
                "Skeuomorph live preview card bevel corner radius must match cornerMedium (light=$light)",
                LayoutPacks.SKEUOMORPH.cornerMedium,
                bevel.cornerRadius,
            )
            assertFalse("Bordered Skeuomorph live preview card must not draw a duplicate bevel rim (light=$light)", bevel.drawRim)
            assertTrue(
                "Skeuomorph live preview card must not install rectangular Bevel3DFrameElement (light=$light)",
                previewModifiers.map { it.modifier }.none { it is Bevel3DFrameElement },
            )
            assertEquals(
                "Skeuomorph live preview card must render one non-zero shadow modifier without stacking (light=$light)",
                1,
                previewModifiers.count { it.isNonZeroShadowModifier() },
            )
        }
    }

    @Test
    fun skeuomorphShellWideRailAndCompactDockTabsDepressOnPressAndSelectOnRelease() {
        val host = testApp().host
        var useLight by mutableStateOf(true)
        var wideMode by mutableStateOf(true)
        var selectedDestination by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = LayoutPacks.SKEUOMORPH) {
                val state = ShellChromeState(
                    title = "Local Chat",
                    subtitle = "Welcome Island · 128,128",
                    balance = "L$1,250",
                    isWide = wideMode,
                    snack = remember { SnackbarHostState() },
                    host = host,
                    destinationBadges = emptyMap(),
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selectedDestination,
                    onSelectDestination = { selectedDestination = it },
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                )
                SkeuomorphShell(state = state) {
                    Box(modifier = Modifier.size(16.dp))
                }
            }
        }

        for (light in listOf(true, false)) {
            for (wide in listOf(true, false)) {
                composeRule.runOnUiThread {
                    useLight = light
                    wideMode = wide
                    selectedDestination = NavDestination.CHAT
                }
                composeRule.waitForIdle()

                val containerTag = if (wide) "shell_skeuomorph_rail" else "shell_skeuomorph_dock"
                val _ = composeRule.onNodeWithTag(containerTag).assertIsDisplayed()

                val activeTabBevel = modifierInfoForTag("nav_tab_chat")
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertFalse("Active Skeuomorph tab must be recessed (light=$light, wide=$wide)", activeTabBevel.raised)

                val inactiveTabNode = composeRule.onNodeWithTag("nav_tab_world")
                val _ = inactiveTabNode.assertIsDisplayed()
                val idleBevel = modifierInfoForTag("nav_tab_world")
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertTrue("Inactive Skeuomorph tab must start raised (light=$light, wide=$wide)", idleBevel.raised)

                val _ = inactiveTabNode.performTouchInput { down(center) }
                composeRule.mainClock.advanceTimeBy(150L)
                composeRule.waitForIdle()
                val pressedBevel = modifierInfoForTag("nav_tab_world")
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertFalse("Pressed Skeuomorph tab must depress (light=$light, wide=$wide)", pressedBevel.raised)

                val _ = inactiveTabNode.performTouchInput { up() }
                composeRule.waitForIdle()
                assertEquals(
                    "Releasing Skeuomorph tab must trigger tab selection (light=$light, wide=$wide)",
                    NavDestination.WORLD,
                    selectedDestination,
                )
                val selectedBevel = modifierInfoForTag("nav_tab_world")
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertFalse("Newly selected Skeuomorph tab must remain recessed (light=$light, wide=$wide)", selectedBevel.raised)
                val previouslySelectedBevel = modifierInfoForTag("nav_tab_chat")
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertTrue("Previously selected Skeuomorph tab must return to raised (light=$light, wide=$wide)", previouslySelectedBevel.raised)
            }
        }
    }

    @Test
    fun skeuomorphHudChipDepressesOnPressAndDisabledChipDoesNotDepress() {
        var useLight by mutableStateOf(true)
        var chipSelected by mutableStateOf(false)
        var disabledClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = LayoutPacks.SKEUOMORPH) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedHudChip(
                        label = "Hover",
                        selected = chipSelected,
                        onClick = { chipSelected = !chipSelected },
                        modifier = Modifier.testTag("press_hud_chip_enabled"),
                    )
                    ThemedHudChip(
                        label = "Locked",
                        enabled = false,
                        onClick = { disabledClicks += 1 },
                        modifier = Modifier.testTag("press_hud_chip_disabled"),
                    )
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                useLight = light
                chipSelected = false
                disabledClicks = 0
            }
            composeRule.waitForIdle()

            val enabledNode = composeRule.onNodeWithTag("press_hud_chip_enabled")
            val idleBevel = modifierInfoForTag("press_hud_chip_enabled")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertTrue("Inactive enabled HUD chip must start raised (light=$light)", idleBevel.raised)

            val _ = enabledNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val pressedBevel = modifierInfoForTag("press_hud_chip_enabled")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("Pressed enabled HUD chip must depress (light=$light)", pressedBevel.raised)

            val _ = enabledNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertTrue("Releasing enabled HUD chip must toggle selection (light=$light)", chipSelected)
            val selectedBevel = modifierInfoForTag("press_hud_chip_enabled")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("Selected HUD chip must stay recessed (light=$light)", selectedBevel.raised)

            val disabledNode = composeRule.onNodeWithTag("press_hud_chip_disabled")
            val disabledIdleBevel = modifierInfoForTag("press_hud_chip_disabled")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertTrue("Disabled HUD chip must start raised (light=$light)", disabledIdleBevel.raised)
            assertFalse("Disabled HUD chip must forward enabled=false (light=$light)", disabledIdleBevel.enabled)

            val _ = disabledNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val disabledPressedBevel = modifierInfoForTag("press_hud_chip_disabled")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertTrue("Disabled HUD chip must not depress on pointer down (light=$light)", disabledPressedBevel.raised)

            val _ = disabledNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertEquals("Disabled HUD chip must not fire clicks (light=$light)", 0, disabledClicks)
        }
    }

    @Test
    fun skeuomorphMoreHubTileAndProfileCardDepressOnPressAndRestoreOnRelease() {
        var useLight by mutableStateOf(true)
        var profileClicks by mutableIntStateOf(0)
        var tileClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = LayoutPacks.SKEUOMORPH) {
                val layout = LocalLinkpointLayout.current
                val look = LocalLinkpointLook.current
                val hubChrome = resolveMoreHubChromeConfig(
                    layout = layout,
                    look = look,
                    glassEnabled = false,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MoreProfileCard(
                        accountLabel = "Resident Tester",
                        presenceStatus = PresenceStatus.ONLINE,
                        layout = layout,
                        look = look,
                        hubChrome = hubChrome,
                        glassEnabled = false,
                        onClick = { profileClicks += 1 },
                    )
                    MoreHubTile(
                        tile = MoreHubTileModel(
                            testTag = "more_item_outfits",
                            title = "Outfits",
                            subtitle = "Saved looks",
                            icon = Icons.Filled.Tune,
                            onClick = { tileClicks += 1 },
                        ),
                        layout = layout,
                        look = look,
                        hubChrome = hubChrome,
                        tileShape = look.tileShape,
                        tileSurfaceColor = hubChrome.tileSurfaceColor,
                        profileAndTileBorder = hubChrome.profileAndTileBorder,
                        isFrosted = false,
                    )
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                useLight = light
                profileClicks = 0
                tileClicks = 0
            }
            composeRule.waitForIdle()

            for (tag in listOf("more_item_my_profile", "more_item_outfits")) {
                val node = composeRule.onNodeWithTag(tag)
                val _ = node.assertExists().assertIsDisplayed()
                val idleBevel = modifierInfoForTag(tag)
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertTrue("Skeuomorph $tag must start raised (light=$light)", idleBevel.raised)

                val _ = node.performTouchInput { down(center) }
                composeRule.waitForIdle()
                val pressedBevel = modifierInfoForTag(tag)
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertFalse("Skeuomorph $tag must depress on pointer down (light=$light)", pressedBevel.raised)

                val _ = node.performTouchInput { up() }
                composeRule.waitForIdle()
                val releasedBevel = modifierInfoForTag(tag)
                    .map { it.modifier }
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertTrue("Skeuomorph $tag must restore raised=true on release (light=$light)", releasedBevel.raised)
            }
            assertEquals("MoreProfileCard must fire click on release (light=$light)", 1, profileClicks)
            assertEquals("MoreHubTile must fire click on release (light=$light)", 1, tileClicks)
        }
    }

    @Test
    fun skeuomorphDesktopChromeControlsDepressOnPressAndPreserveRetroBevels() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        var useLight by mutableStateOf(true)
        var themeHighContrast by mutableStateOf(false)
        var localHighContrastOverride by mutableStateOf(false)
        var triggerExpanded by mutableStateOf(false)
        var pillFocused by mutableStateOf(false)
        var toggleActive by mutableStateOf(false)
        var disabledToggleClicks by mutableIntStateOf(0)
        var statusActive by mutableStateOf(false)
        var disabledStatusClicks by mutableIntStateOf(0)
        var capturedNavIndicatorShape: Shape? = null

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = pack, highContrastOverride = themeHighContrast) {
                val effectiveLocalHighContrast = localHighContrastOverride || LocalHighContrastEnabled.current
                val overflowScrollState = rememberScrollState()
                CompositionLocalProvider(LocalHighContrastEnabled provides effectiveLocalHighContrast) {
                    capturedNavIndicatorShape = LocalLinkpointLook.current.navIndicatorShape
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DesktopMenuBarTrigger(
                            label = "World",
                            expanded = triggerExpanded,
                            containerColor = if (triggerExpanded) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            onClick = { triggerExpanded = !triggerExpanded },
                            modifier = Modifier.testTag("press_desktop_trigger"),
                        )
                        DesktopTaskbarWindowPill(
                            title = "Inventory",
                            isFocused = pillFocused,
                            isMinimized = false,
                            onClick = { pillFocused = !pillFocused },
                            modifier = Modifier.testTag("press_desktop_pill"),
                        )
                        DesktopTaskbarToggleButton(
                            accessibleLabel = "Camera",
                            active = toggleActive,
                            enabled = true,
                            onClick = { toggleActive = !toggleActive },
                            modifier = Modifier.testTag("press_desktop_toggle_enabled"),
                        ) {
                            Text("CAM")
                        }
                        DesktopTaskbarToggleButton(
                            accessibleLabel = "Locked",
                            active = false,
                            enabled = false,
                            onClick = { disabledToggleClicks += 1 },
                            modifier = Modifier.testTag("press_desktop_toggle_disabled"),
                        ) {
                            Text("OFF")
                        }
                        DesktopStatusActionButton(
                            onClick = { statusActive = !statusActive },
                            active = statusActive,
                            enabled = true,
                            modifier = Modifier.testTag("press_desktop_status_enabled"),
                        ) {
                            Text("L$ 500")
                        }
                        DesktopStatusActionButton(
                            onClick = { disabledStatusClicks += 1 },
                            active = false,
                            enabled = false,
                            modifier = Modifier.testTag("press_desktop_status_disabled"),
                        ) {
                            Text("OFF")
                        }
                        DesktopOverflowChevronButton(
                            isStart = false,
                            isRtl = false,
                            scrollState = overflowScrollState,
                            tint = MaterialTheme.colorScheme.onSurface,
                            useFlatWireframeOverflowChrome = false,
                            ruleWidth = 1.dp,
                            surfaceBackground = MaterialTheme.colorScheme.surfaceContainer,
                            testTag = "press_desktop_overflow_chevron",
                            modifier = Modifier.size(48.dp),
                        )
                    }
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                pack = LayoutPacks.SKEUOMORPH
                useLight = light
                themeHighContrast = false
                localHighContrastOverride = false
                triggerExpanded = false
                pillFocused = false
                toggleActive = false
                disabledToggleClicks = 0
                statusActive = false
                disabledStatusClicks = 0
            }
            composeRule.waitForIdle()

            val expectedNavIndicatorRadius = resolveThemedSurfaceUniformCornerRadius(
                requireNotNull(capturedNavIndicatorShape),
            )

            for (
            tag in listOf(
                "press_desktop_trigger",
                "press_desktop_pill",
                "press_desktop_toggle_enabled",
                "press_desktop_status_enabled",
                "press_desktop_overflow_chevron",
            )
            ) {
                val node = composeRule.onNodeWithTag(tag)
                val _ = node.assertExists().assertIsDisplayed()
                val idleMods = subtreeModifiersForTag(tag)
                assertTrue("Skeuomorph $tag must attach zero Bevel3DFrameElements (light=$light)", idleMods.none { it is Bevel3DFrameElement })
                val idleBevel = idleMods.filterIsInstance<RoundedTactileBevelElement>().single()
                assertTrue("Skeuomorph $tag must start raised (light=$light)", idleBevel.raised)
                if (tag == "press_desktop_overflow_chevron") {
                    assertEquals(
                        "Skeuomorph DesktopOverflowChevronButton must match navIndicatorShape radius (light=$light)",
                        expectedNavIndicatorRadius,
                        idleBevel.cornerRadius,
                    )
                    assertTrue(
                        "Skeuomorph DesktopOverflowChevronButton must clip to navIndicatorShape (light=$light)",
                        idleMods.any { mod ->
                            val text = mod.toString()
                            text.contains("clip=true") && text.contains(capturedNavIndicatorShape.toString())
                        },
                    )
                }

                val _ = node.performTouchInput { down(center) }
                composeRule.waitForIdle()
                val pressedBevel = subtreeModifiersForTag(tag)
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertFalse("Skeuomorph $tag must depress on pointer down (light=$light)", pressedBevel.raised)

                val _ = node.performTouchInput { up() }
                composeRule.waitForIdle()
            }
            assertTrue("Releasing DesktopMenuBarTrigger toggles expanded (light=$light)", triggerExpanded)
            assertTrue("Releasing DesktopTaskbarWindowPill toggles focused (light=$light)", pillFocused)
            assertTrue("Releasing DesktopTaskbarToggleButton toggles active (light=$light)", toggleActive)
            assertTrue("Releasing DesktopStatusActionButton toggles active (light=$light)", statusActive)

            val activeStatusBevel = subtreeModifiersForTag("press_desktop_status_enabled")
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("Active DesktopStatusActionButton must stay depressed (light=$light)", activeStatusBevel.raised)

            val releasedOverflowBevel = subtreeModifiersForTag("press_desktop_overflow_chevron")
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertTrue("Released DesktopOverflowChevronButton must return to raised (light=$light)", releasedOverflowBevel.raised)

            for (disabledTag in listOf("press_desktop_toggle_disabled", "press_desktop_status_disabled")) {
                val disabledNode = composeRule.onNodeWithTag(disabledTag)
                val disabledIdleBevel = subtreeModifiersForTag(disabledTag)
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertTrue("Disabled $disabledTag must start raised (light=$light)", disabledIdleBevel.raised)
                assertFalse("Disabled $disabledTag must pass enabled=false to bevel (light=$light)", disabledIdleBevel.enabled)

                val _ = disabledNode.performTouchInput { down(center) }
                composeRule.waitForIdle()
                val disabledPressedBevel = subtreeModifiersForTag(disabledTag)
                    .filterIsInstance<RoundedTactileBevelElement>()
                    .single()
                assertTrue("Disabled $disabledTag must not depress on pointer down (light=$light)", disabledPressedBevel.raised)

                val _ = disabledNode.performTouchInput { up() }
                composeRule.waitForIdle()
            }
            assertEquals("Disabled DesktopTaskbarToggleButton must not fire clicks (light=$light)", 0, disabledToggleClicks)
            assertEquals("Disabled DesktopStatusActionButton must not fire clicks (light=$light)", 0, disabledStatusClicks)
        }

        // High-contrast mode (via either LinkpointTheme.highContrast or LocalHighContrastEnabled)
        // suppresses Skeuomorph RoundedTactileBevelElement attachment on telemetry and overflow buttons.
        for ((themeHc, localHc) in listOf(true to false, false to true)) {
            composeRule.runOnUiThread {
                pack = LayoutPacks.SKEUOMORPH
                useLight = true
                themeHighContrast = themeHc
                localHighContrastOverride = localHc
                statusActive = false
                disabledStatusClicks = 0
            }
            composeRule.waitForIdle()

            for (
            tag in listOf(
                "press_desktop_status_enabled",
                "press_desktop_status_disabled",
                "press_desktop_overflow_chevron",
            )
            ) {
                val node = composeRule.onNodeWithTag(tag)
                val _ = node.assertExists().assertIsDisplayed()
                val mods = subtreeModifiersForTag(tag)
                assertTrue(
                    "High-contrast Skeuomorph $tag must attach zero RoundedTactileBevelElements (themeHc=$themeHc, localHc=$localHc)",
                    mods.none { it is RoundedTactileBevelElement },
                )
                assertTrue(
                    "High-contrast Skeuomorph $tag must attach zero Bevel3DFrameElements (themeHc=$themeHc, localHc=$localHc)",
                    mods.none { it is Bevel3DFrameElement },
                )
            }
            val _ = composeRule.onNodeWithTag("press_desktop_status_enabled").performClick()
            composeRule.waitForIdle()
            assertTrue(
                "High-contrast Skeuomorph DesktopStatusActionButton must remain interactive (themeHc=$themeHc, localHc=$localHc)",
                statusActive,
            )
        }

        // Win95 and Winamp sink enabled Bevel3DFrameElement controls on press, attach zero
        // RoundedTactileBevelElements, and keep disabled toggles raised.
        for (retroPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            composeRule.runOnUiThread {
                pack = retroPack
                useLight = true
                themeHighContrast = false
                localHighContrastOverride = false
                triggerExpanded = false
                pillFocused = false
                toggleActive = false
                disabledToggleClicks = 0
                statusActive = false
                disabledStatusClicks = 0
            }
            composeRule.waitForIdle()

            for (
            tag in listOf(
                "press_desktop_trigger",
                "press_desktop_pill",
                "press_desktop_toggle_enabled",
                "press_desktop_status_enabled",
                "press_desktop_overflow_chevron",
            )
            ) {
                val node = composeRule.onNodeWithTag(tag)
                val idleMods = subtreeModifiersForTag(tag)
                assertTrue(
                    "${retroPack.key} $tag must attach zero RoundedTactileBevelElements",
                    idleMods.none { it is RoundedTactileBevelElement },
                )
                val idleSharp = idleMods.filterIsInstance<Bevel3DFrameElement>().single()
                assertFalse("${retroPack.key} idle $tag Bevel3DFrameElement must be raised (sunken=false)", idleSharp.sunken)

                val _ = node.performTouchInput { down(center) }
                composeRule.waitForIdle()
                val pressedMods = subtreeModifiersForTag(tag)
                assertTrue(
                    "${retroPack.key} pressed $tag must attach zero RoundedTactileBevelElements",
                    pressedMods.none { it is RoundedTactileBevelElement },
                )
                val pressedSharp = pressedMods
                    .filterIsInstance<Bevel3DFrameElement>()
                    .single()
                assertTrue(
                    "${retroPack.key} $tag Bevel3DFrameElement must sink on pointer down (sunken=true)",
                    pressedSharp.sunken,
                )

                val _ = node.performTouchInput { up() }
                composeRule.waitForIdle()
            }
            assertTrue("${retroPack.key} releasing DesktopMenuBarTrigger toggles expanded", triggerExpanded)
            assertTrue("${retroPack.key} releasing DesktopTaskbarWindowPill toggles focused", pillFocused)
            assertTrue("${retroPack.key} releasing DesktopTaskbarToggleButton toggles active", toggleActive)
            assertTrue("${retroPack.key} releasing DesktopStatusActionButton toggles active", statusActive)

            val activeRetroStatus = subtreeModifiersForTag("press_desktop_status_enabled")
                .filterIsInstance<Bevel3DFrameElement>()
                .single()
            assertTrue("${retroPack.key} active DesktopStatusActionButton must stay sunken", activeRetroStatus.sunken)

            for (disabledTag in listOf("press_desktop_toggle_disabled", "press_desktop_status_disabled")) {
                val disabledNode = composeRule.onNodeWithTag(disabledTag)
                val disabledIdleMods = subtreeModifiersForTag(disabledTag)
                assertTrue(
                    "${retroPack.key} disabled $disabledTag must attach zero RoundedTactileBevelElements",
                    disabledIdleMods.none { it is RoundedTactileBevelElement },
                )
                val disabledIdleSharp = disabledIdleMods.filterIsInstance<Bevel3DFrameElement>().single()
                assertFalse("${retroPack.key} disabled $disabledTag must start raised", disabledIdleSharp.sunken)

                val _ = disabledNode.performTouchInput { down(center) }
                composeRule.waitForIdle()
                val disabledPressedSharp = subtreeModifiersForTag(disabledTag)
                    .filterIsInstance<Bevel3DFrameElement>()
                    .single()
                assertFalse(
                    "${retroPack.key} disabled $disabledTag must stay raised on pointer down",
                    disabledPressedSharp.sunken,
                )

                val _ = disabledNode.performTouchInput { up() }
                composeRule.waitForIdle()
            }
            assertEquals("${retroPack.key} disabled DesktopTaskbarToggleButton must not fire clicks", 0, disabledToggleClicks)
            assertEquals("${retroPack.key} disabled DesktopStatusActionButton must not fire clicks", 0, disabledStatusClicks)
        }
    }

    @Test
    fun resolveCardShadowElevationZeroesSkeuomorphInHighContrastWhilePreservingOtherPacks() {
        assertEquals(2.dp, resolveCardShadowElevation(LayoutPacks.SKEUOMORPH, highContrast = false))
        assertEquals(0.dp, resolveCardShadowElevation(LayoutPacks.SKEUOMORPH, highContrast = true))
        assertEquals(0.dp, resolveCardShadowElevation(LayoutPacks.WIN95, highContrast = false))
        assertEquals(0.dp, resolveCardShadowElevation(LayoutPacks.WIN95, highContrast = true))
        assertEquals(0.dp, resolveCardShadowElevation(LayoutPacks.WINAMP, highContrast = false))
        assertEquals(0.dp, resolveCardShadowElevation(LayoutPacks.WINAMP, highContrast = true))

        // Non-Skeuomorph CardStyle.BOX packs keep unchanged elevation and usesWireframeHudChrome behavior.
        assertEquals(
            resolveCardShadowElevation(LayoutPacks.BRUTALIST, highContrast = false),
            resolveCardShadowElevation(LayoutPacks.BRUTALIST, highContrast = true),
        )
        assertEquals(
            resolveCardShadowElevation(LayoutPacks.TERMINAL, highContrast = false),
            resolveCardShadowElevation(LayoutPacks.TERMINAL, highContrast = true),
        )

        for (palette in listOf(lightPalette(), darkPalette())) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
            val standardLook = LookResolver.resolve(LayoutPacks.SKEUOMORPH, cs, extra, highContrast = false)
            val highContrastLook = LookResolver.resolve(LayoutPacks.SKEUOMORPH, cs, extra, highContrast = true)

            assertEquals("Standard Skeuomorph cardShadowElevation must stay 2.dp", 2.dp, standardLook.cardShadowElevation)
            assertEquals("Standard Skeuomorph cardElevation must stay 2.dp", 2.dp, standardLook.cardElevation)
            assertEquals("Standard Skeuomorph cardTonalElevation must stay 2.dp", 2.dp, standardLook.cardTonalElevation)

            assertEquals("HC Skeuomorph cardShadowElevation must collapse to 0.dp", 0.dp, highContrastLook.cardShadowElevation)
            assertEquals("HC Skeuomorph cardElevation must collapse to 0.dp", 0.dp, highContrastLook.cardElevation)
            assertEquals("HC Skeuomorph cardTonalElevation must collapse to 0.dp", 0.dp, highContrastLook.cardTonalElevation)
            assertEquals(
                "HC Skeuomorph must keep SurfaceTreatment.BEVEL",
                SurfaceTreatment.BEVEL,
                highContrastLook.surfaceTreatment,
            )
        }
    }

    @Test
    fun skeuomorphHighContrastRendersHudChipsNearbyChatAndWorldChatBarAtZeroShadowElevation() {
        val app = testApp()
        var useLight by mutableStateOf(true)
        val toastEntry = ChatEntry(
            id = 99L,
            timestampMs = 1_700_000_000_000L,
            kind = ChatKind.LOCAL,
            fromId = null,
            fromName = "Resident",
            text = "High contrast nearby chat toast",
        )
        val activeToasts = listOf(NearbyChatToastItem(entry = toastEntry, expiresAtMs = 1_700_000_010_000L))

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = LayoutPacks.SKEUOMORPH, highContrastOverride = true) {
                val look = LocalLinkpointLook.current
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedHudChip(
                        label = "Active",
                        active = true,
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = {},
                        modifier = Modifier.testTag("hc_hud_chip_active"),
                    )
                    ThemedHudChip(
                        label = "Inactive",
                        active = false,
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = {},
                        modifier = Modifier.testTag("hc_hud_chip_inactive"),
                    )
                    NearbyChatOverlayStrip(
                        toasts = activeToasts,
                        translationStates = emptyMap(),
                        privacyShieldActive = false,
                        shape = look.feedShape,
                        onTapToast = {},
                    )
                    WorldChatBar(
                        host = app.host,
                        focusRequester = remember { FocusRequester() },
                        onOpenFullChat = {},
                    )
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                useLight = light
            }
            composeRule.waitForIdle()

            val activeChipMods = modifierInfoForTag("hc_hud_chip_active")
            val inactiveChipMods = modifierInfoForTag("hc_hud_chip_inactive")
            val toastMods = modifierInfoForTag("world_chat_toast_item_99")
            val chatBarMods = modifierInfoForTag("world_chat_bar")

            assertEquals(
                "Active ThemedHudChip must have zero drop shadows in Skeuomorph HC (light=$light)",
                0,
                activeChipMods.count { it.isNonZeroShadowModifier() },
            )
            assertEquals(
                "Inactive ThemedHudChip must have zero drop shadows in Skeuomorph HC (light=$light)",
                0,
                inactiveChipMods.count { it.isNonZeroShadowModifier() },
            )
            assertEquals(
                "NearbyChatOverlayStrip toast pill must have zero drop shadows in Skeuomorph HC (light=$light)",
                0,
                toastMods.count { it.isNonZeroShadowModifier() },
            )
            assertEquals(
                "WorldChatBar must have zero drop shadows in Skeuomorph HC (light=$light)",
                0,
                chatBarMods.count { it.isNonZeroShadowModifier() },
            )
        }
    }

    @Test
    fun skeuomorphNearbyChatToastDepressesBevelOnPressAndRestoresOnRelease() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        var useLight by mutableStateOf(true)
        var toastTaps by mutableIntStateOf(0)
        val firstToast = NearbyChatToastItem(
            entry = ChatEntry(
                id = 101L,
                timestampMs = 1_700_000_000_000L,
                kind = ChatKind.LOCAL,
                fromId = null,
                fromName = "Alice",
                text = "First tactile toast",
            ),
            expiresAtMs = 1_700_000_010_000L,
        )
        val secondToast = NearbyChatToastItem(
            entry = ChatEntry(
                id = 102L,
                timestampMs = 1_700_000_001_000L,
                kind = ChatKind.LOCAL,
                fromId = null,
                fromName = "Bob",
                text = "Second tactile toast",
            ),
            expiresAtMs = 1_700_000_011_000L,
        )

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = pack) {
                val look = LocalLinkpointLook.current
                NearbyChatOverlayStrip(
                    toasts = listOf(firstToast, secondToast),
                    translationStates = emptyMap(),
                    privacyShieldActive = false,
                    shape = look.feedShape,
                    onTapToast = { toastTaps += 1 },
                )
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                pack = LayoutPacks.SKEUOMORPH
                useLight = light
            }
            composeRule.waitForIdle()

            val firstNode = composeRule.onNodeWithTag("world_chat_toast_item_101")
            val _ = firstNode.assertExists().assertIsDisplayed()

            val idleFirstBevel = modifierInfoForTag("world_chat_toast_item_101")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            val idleSecondBevel = modifierInfoForTag("world_chat_toast_item_102")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertTrue("Idle first toast bevel must be raised (light=$light)", idleFirstBevel.raised)
            assertFalse("Toast bevel must not draw duplicate rim (light=$light)", idleFirstBevel.drawRim)
            assertTrue("Idle second toast bevel must be raised (light=$light)", idleSecondBevel.raised)

            val _ = firstNode.performTouchInput { down(center) }
            composeRule.waitForIdle()

            val pressedFirstBevel = modifierInfoForTag("world_chat_toast_item_101")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            val siblingBevelWhileFirstPressed = modifierInfoForTag("world_chat_toast_item_102")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse(
                "Pressed Skeuomorph chat toast must depress bevel (raised = false) (light=$light)",
                pressedFirstBevel.raised,
            )
            assertTrue(
                "Sibling chat toast must stay raised while another toast is pressed (light=$light)",
                siblingBevelWhileFirstPressed.raised,
            )

            val tapsBeforeRelease = toastTaps
            val _ = firstNode.performTouchInput { up() }
            composeRule.waitForIdle()

            val releasedFirstBevel = modifierInfoForTag("world_chat_toast_item_101")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertTrue(
                "Released Skeuomorph chat toast must restore raised bevel (light=$light)",
                releasedFirstBevel.raised,
            )
            assertEquals(
                "Releasing touch on chat toast must fire onTapToast callback (light=$light)",
                tapsBeforeRelease + 1,
                toastTaps,
            )
        }

        // Non-Skeuomorph packs attach zero RoundedTactileBevelElements to chat toasts.
        for (nonSkeuoPack in listOf(LayoutPacks.DEFAULT, LayoutPacks.WIN95)) {
            composeRule.runOnUiThread {
                pack = nonSkeuoPack
                useLight = true
            }
            composeRule.waitForIdle()
            val nonSkeuoBevels = modifierInfoForTag("world_chat_toast_item_101")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
            assertTrue(
                "${nonSkeuoPack.key} chat toast must not install RoundedTactileBevelElement",
                nonSkeuoBevels.isEmpty(),
            )
        }
    }

    @Test
    fun skeuomorphLongPressHudChipDepressesOnPressAndDisabledDoesNotAcrossLightAndDark() {
        var useLight by mutableStateOf(true)
        var clicks by mutableIntStateOf(0)
        var longClicks by mutableIntStateOf(0)
        var disabledClicks by mutableIntStateOf(0)
        var disabledLongClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = LayoutPacks.SKEUOMORPH) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedHudChip(
                        label = "Cam",
                        onClick = { clicks += 1 },
                        onLongClick = { longClicks += 1 },
                        onLongClickLabel = "Camera presets",
                        modifier = Modifier.testTag("long_press_hud_chip_enabled"),
                    )
                    ThemedHudChip(
                        label = "Locked Cam",
                        enabled = false,
                        onClick = { disabledClicks += 1 },
                        onLongClick = { disabledLongClicks += 1 },
                        onLongClickLabel = "Camera presets",
                        modifier = Modifier.testTag("long_press_hud_chip_disabled"),
                    )
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                useLight = light
                clicks = 0
                longClicks = 0
                disabledClicks = 0
                disabledLongClicks = 0
            }
            composeRule.waitForIdle()

            val enabledNode = composeRule.onNodeWithTag("long_press_hud_chip_enabled")
            val _ = enabledNode.assertExists().assertIsDisplayed()
            val idleBevel = modifierInfoForTag("long_press_hud_chip_enabled")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertTrue("Idle enabled long-press HUD chip must start raised (light=$light)", idleBevel.raised)
            assertTrue("Idle enabled long-press HUD chip must forward enabled=true (light=$light)", idleBevel.enabled)

            val _ = enabledNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val pressedBevel = modifierInfoForTag("long_press_hud_chip_enabled")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse(
                "Pressed enabled long-press HUD chip must depress bevel (raised = false) (light=$light)",
                pressedBevel.raised,
            )

            val _ = enabledNode.performTouchInput { up() }
            composeRule.waitForIdle()
            val releasedBevel = modifierInfoForTag("long_press_hud_chip_enabled")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertTrue(
                "Released enabled long-press HUD chip must restore raised bevel (light=$light)",
                releasedBevel.raised,
            )
            assertEquals("Releasing long-press HUD chip must fire onClick (light=$light)", 1, clicks)
            assertEquals("Quick tap must not fire onLongClick (light=$light)", 0, longClicks)

            val disabledNode = composeRule.onNodeWithTag("long_press_hud_chip_disabled")
            val _ = disabledNode.assertExists().assertIsDisplayed()
            val disabledIdleBevel = modifierInfoForTag("long_press_hud_chip_disabled")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertTrue("Disabled long-press HUD chip must start raised (light=$light)", disabledIdleBevel.raised)
            assertFalse("Disabled long-press HUD chip must forward enabled=false (light=$light)", disabledIdleBevel.enabled)

            val _ = disabledNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val disabledPressedBevel = modifierInfoForTag("long_press_hud_chip_disabled")
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertTrue(
                "Disabled long-press HUD chip must remain raised on pointer down (light=$light)",
                disabledPressedBevel.raised,
            )

            val _ = disabledNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertEquals("Disabled long-press HUD chip must not fire onClick (light=$light)", 0, disabledClicks)
            assertEquals("Disabled long-press HUD chip must not fire onLongClick (light=$light)", 0, disabledLongClicks)
        }
    }

    @Test
    fun recessedSkeuomorphHudChipSuppressesShadowAndBevelWhileNonRecessedAndRetroRemainUnchanged() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.SKEUOMORPH)
        var useLight by mutableStateOf(true)

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(palette = palette, layout = pack) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedHudChip(
                        label = "Recessed Cam",
                        recessed = true,
                        onClick = {},
                        onLongClick = {},
                        onLongClickLabel = "Camera presets",
                        modifier = Modifier.testTag("hud_chip_recessed_long_press"),
                    )
                    ThemedHudChip(
                        label = "Recessed Active",
                        selected = true,
                        recessed = true,
                        onClick = {},
                        modifier = Modifier.testTag("hud_chip_recessed_active"),
                    )
                    ThemedHudChip(
                        label = "Raised Cam",
                        recessed = false,
                        onClick = {},
                        onLongClick = {},
                        onLongClickLabel = "Camera presets",
                        modifier = Modifier.testTag("hud_chip_non_recessed"),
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

            for (recessedTag in listOf("hud_chip_recessed_long_press", "hud_chip_recessed_active")) {
                val _ = composeRule.onNodeWithTag(recessedTag).assertExists().assertIsDisplayed()
                val modInfo = modifierInfoForTag(recessedTag)
                assertEquals(
                    "Recessed Skeuomorph ThemedHudChip ($recessedTag) must emit zero drop shadows (light=$light)",
                    0,
                    modInfo.count { it.isNonZeroShadowModifier() },
                )
                val subtreeMods = subtreeModifiersForTag(recessedTag)
                assertTrue(
                    "Recessed Skeuomorph ThemedHudChip ($recessedTag) must emit no RoundedTactileBevelElement (light=$light)",
                    subtreeMods.filterIsInstance<RoundedTactileBevelElement>().isEmpty(),
                )
                assertTrue(
                    "Recessed Skeuomorph ThemedHudChip ($recessedTag) must retain its explicit recessed overlay border (light=$light)",
                    subtreeMods.any { it::class.java.simpleName.contains("Border", ignoreCase = true) },
                )
            }

            val nonRecessedModInfo = modifierInfoForTag("hud_chip_non_recessed")
            assertEquals(
                "Non-recessed Skeuomorph ThemedHudChip must retain its single drop shadow (light=$light)",
                1,
                nonRecessedModInfo.count { it.isNonZeroShadowModifier() },
            )
            val nonRecessedBevel = nonRecessedModInfo
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertTrue(
                "Non-recessed Skeuomorph ThemedHudChip must remain raised (light=$light)",
                nonRecessedBevel.raised,
            )
        }

        // Sharp Win95 and Winamp Classic chips keep their retro Bevel3DFrameElement unchanged.
        for (retroPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            composeRule.runOnUiThread {
                pack = retroPack
                useLight = true
            }
            composeRule.waitForIdle()
            val retroSubtree = subtreeModifiersForTag("hud_chip_recessed_long_press")
            assertTrue(
                "${retroPack.key} ThemedHudChip must retain Bevel3DFrameElement",
                retroSubtree.filterIsInstance<Bevel3DFrameElement>().isNotEmpty(),
            )
            assertTrue(
                "${retroPack.key} ThemedHudChip must not install RoundedTactileBevelElement",
                retroSubtree.filterIsInstance<RoundedTactileBevelElement>().isEmpty(),
            )
        }
    }
}
