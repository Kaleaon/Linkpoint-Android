package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ModifierInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.supportsGlassEffects
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.resolveHudSurfaceOverrideCornerRadii
import app.linkpoint.viewer.ui.components.resolveRoundedTactileBevelPalette
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceBackdropPolicy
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
                    NearbyChatOverlayStripForTest(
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
                LiveDesignPreviewCardForTest(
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
}
