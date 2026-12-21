package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.QuickReplySendResult
import app.linkpoint.viewer.QuickReplyToastCandidate
import app.linkpoint.viewer.QuickReplyToastContext
import app.linkpoint.viewer.QuickReplyToastController
import app.linkpoint.viewer.QuickReplyToastKind
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.PrivacyShieldScreenshotBanner
import app.linkpoint.viewer.ui.RegionRestartCountdownBadge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedSurfaceOverlaysContractTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedSurfaceShadowElevationZeroesForShaderBackdropAndShadowPolicyNoneAcrossAllPacks() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            val expectedNonShader = if (look.shadowPolicy == ShadowPolicy.NONE) 0.dp else 8.dp

            assertEquals(
                "${pack.key}: useShaderBackdrop=true must always zero shadowElevation",
                0.dp,
                resolveThemedSurfaceShadowElevation(
                    look = look,
                    styleElevation = 4.dp,
                    shadowElevation = 8.dp,
                    useShaderBackdrop = true,
                ),
            )
            assertEquals(
                "${pack.key}: shadowPolicy=${look.shadowPolicy} non-shader shadowElevation mismatch",
                expectedNonShader,
                resolveThemedSurfaceShadowElevation(
                    look = look,
                    styleElevation = 4.dp,
                    shadowElevation = 8.dp,
                    useShaderBackdrop = false,
                ),
            )
        }
    }

    @Test
    fun themedSurfaceStyleMeetsWcagAaAcrossAll64PalettesBy21LayoutPacks() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)

        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)

                for (role in ThemedSurfaceRole.entries) {
                    val style = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = scheme,
                        role = role,
                    )
                    val bgRef = when {
                        style.containerColor == Color.Transparent -> scheme.surface
                        style.containerColor.alpha < 1f -> style.containerColor.compositeOver(scheme.surface)
                        else -> style.containerColor
                    }
                    val label = "${palette.key} x ${pack.key} [$role]"
                    val textContrast = ColorContrast.contrastRatio(style.contentColor, bgRef)
                    assertTrue(
                        "$label content contrast ${"%.2f".format(textContrast)}:1 < 4.5:1",
                        textContrast >= ColorContrast.WCAG_AA_TEXT - 0.01,
                    )
                }
            }
        }
    }

    @Test
    fun quickReplyToastHostHonorsApplyTopInsetPaddingFalseWithoutDoubleHorizontalPadding() {
        val controller = QuickReplyToastController()
        val nowMs = System.currentTimeMillis()
        val _ = controller.offer(
            candidate = QuickReplyToastCandidate(
                kind = QuickReplyToastKind.PRIVATE_IM,
                conversationKey = "im:11111111-1111-1111-1111-111111111111",
                senderId = "sender-1",
                messageTimestampMs = nowMs,
            ),
            title = "Ada Lovelace",
            text = "Meet at the plaza?",
            context = QuickReplyToastContext(nowMs = nowMs, appInForeground = true, doNotDisturb = false),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.POLISHED) {
                Box(modifier = Modifier.width(360.dp)) {
                    QuickReplyToastHost(
                        controller = controller,
                        onSend = { _, _ -> QuickReplySendResult.Sent },
                        onOpen = {},
                        applyTopInsetPadding = false,
                    )
                }
            }
        }

        val card = composeRule.onNodeWithTag("quick_reply_toast_im:11111111-1111-1111-1111-111111111111")
        val _ = card.assertIsDisplayed()
        val bounds = card.getUnclippedBoundsInRoot()
        assertEquals(
            "applyTopInsetPadding = false should not add extra horizontal screen padding",
            0f,
            bounds.left.value,
            1.5f,
        )
    }

    @Test
    fun quickReplyToastCardStacksActionsBelowInputOnCompactWidthWith48dpTargets() {
        val controller = QuickReplyToastController()
        val nowMs = System.currentTimeMillis()
        val key = "im:22222222-2222-2222-2222-222222222222"
        val _ = controller.offer(
            candidate = QuickReplyToastCandidate(
                kind = QuickReplyToastKind.PRIVATE_IM,
                conversationKey = key,
                senderId = "sender-2",
                messageTimestampMs = nowMs,
            ),
            title = "Ada Lovelace",
            text = "Checking compact phone layout",
            context = QuickReplyToastContext(nowMs = nowMs, appInForeground = true, doNotDisturb = false),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.POLISHED) {
                Box(modifier = Modifier.width(320.dp)) {
                    QuickReplyToastHost(
                        controller = controller,
                        onSend = { _, _ -> QuickReplySendResult.Sent },
                        onOpen = {},
                        applyTopInsetPadding = false,
                    )
                }
            }
        }

        val inputNode = composeRule.onNodeWithTag("quick_reply_field_$key")
        val openNode = composeRule.onNodeWithTag("quick_reply_open_$key")
        val sendNode = composeRule.onNodeWithTag("quick_reply_send_$key")

        val _ = inputNode.assertIsDisplayed()
        val _ = openNode.assertIsDisplayed()
        val _ = sendNode.assertIsDisplayed()
        val _ = openNode.assertHeightIsAtLeast(48.dp)
        val _ = sendNode.assertHeightIsAtLeast(48.dp)

        val inputBounds = inputNode.getUnclippedBoundsInRoot()
        val openBounds = openNode.getUnclippedBoundsInRoot()
        val sendBounds = sendNode.getUnclippedBoundsInRoot()

        assertTrue(
            "Compact width (320dp) should stack Open button below input (open.top=${openBounds.top}, input.bottom=${inputBounds.bottom})",
            openBounds.top >= inputBounds.bottom - 1.dp,
        )
        assertTrue(
            "Compact width (320dp) should stack Send button below input (send.top=${sendBounds.top}, input.bottom=${inputBounds.bottom})",
            sendBounds.top >= inputBounds.bottom - 1.dp,
        )
    }

    @Test
    fun migratedOverlaysRenderAcrossShadowPolicyAndShaderPacks() {
        val packs = listOf(
            LayoutPacks.METRO, // ShadowPolicy.NONE
            LayoutPacks.WIN95, // BEVEL
            LayoutPacks.LIQUID_GLASS, // FROSTED shader
            LayoutPacks.FRUTIGER_AERO, // GLOSS shader
        )
        val activePack = androidx.compose.runtime.mutableStateOf(packs.first())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = activePack.value) {
                PrivacyShieldScreenshotBanner(
                    onEnablePrivacyShield = {},
                    onDismiss = {},
                )
                RegionRestartCountdownBadge(
                    remainingSeconds = 95L,
                    testTagName = "region_restart_countdown_badge",
                )
            }
        }

        for (pack in packs) {
            composeRule.runOnIdle { activePack.value = pack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("privacy_shield_screenshot_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("region_restart_countdown_badge").assertIsDisplayed()
        }
    }

    @Test
    fun themedSurfaceTonalElevationZeroesForShaderBackdropAndShadowPolicyNoneAcrossAllPacks() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            val expectedNonShader = if (look.shadowPolicy == ShadowPolicy.NONE) 0.dp else 6.dp

            assertEquals(
                "${pack.key}: useShaderBackdrop=true must always zero tonalElevation",
                0.dp,
                resolveThemedSurfaceTonalElevation(
                    look = look,
                    styleElevation = 4.dp,
                    tonalElevation = 6.dp,
                    useShaderBackdrop = true,
                ),
            )
            assertEquals(
                "${pack.key}: shadowPolicy=${look.shadowPolicy} non-shader tonalElevation mismatch",
                expectedNonShader,
                resolveThemedSurfaceTonalElevation(
                    look = look,
                    styleElevation = 4.dp,
                    tonalElevation = 6.dp,
                    useShaderBackdrop = false,
                ),
            )
        }
    }

    @Test
    fun surfaceAndClickableSurfacePoliciesZeroElevationsOnFlatAndShaderPacksAndApplyTreatments() {
        val palette = Palettes.ALL.first()
        val flatNonePacks = listOf(LayoutPacks.BRUTALIST, LayoutPacks.LCARS, LayoutPacks.METRO)
        for (pack in flatNonePacks) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            assertEquals("${pack.key} cardElevation must be 0.dp", 0.dp, look.cardElevation)

            for (role in ThemedSurfaceRole.entries) {
                val (style, policy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    role = role,
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp,
                )
                assertEquals("${pack.key} [$role] style elevation must be 0.dp", 0.dp, style.elevation)
                assertEquals("${pack.key} [$role] tonalElevation must be 0.dp", 0.dp, policy.tonalElevation)
                assertEquals("${pack.key} [$role] shadowElevation must be 0.dp", 0.dp, policy.shadowElevation)
            }

            val cardPolicy = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                tonalElevation = 6.dp,
                shadowElevation = 6.dp,
            )
            assertEquals("${pack.key} card tonalElevation must be 0.dp", 0.dp, cardPolicy.tonalElevation)
            assertEquals("${pack.key} card shadowElevation must be 0.dp", 0.dp, cardPolicy.shadowElevation)
        }

        // WIN95 BEVEL pack: flat 0.dp default elevation and SurfaceTreatment.BEVEL
        val win95Scheme = buildLinkpointColorScheme(palette, LayoutPacks.WIN95)
        val win95Extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95)
        val win95Look = LookResolver.resolve(LayoutPacks.WIN95, win95Scheme, win95Extra)
        assertEquals(SurfaceTreatment.BEVEL, win95Look.surfaceTreatment)
        val (win95Style, win95Policy) = resolveThemedSurfacePolicy(
            look = win95Look,
            colorScheme = win95Scheme,
            glassEnabled = true,
            role = ThemedSurfaceRole.TILE,
        )
        assertEquals(win95Look.tileShape, win95Style.shape)
        assertEquals(0.dp, win95Policy.tonalElevation)
        assertEquals(0.dp, win95Policy.shadowElevation)

        // GLOSS and FROSTED shader packs: shader backdrop enabled and elevations zeroed
        for (shaderPack in listOf(LayoutPacks.FRUTIGER_AERO, LayoutPacks.LIQUID_GLASS)) {
            val scheme = buildLinkpointColorScheme(palette, shaderPack)
            val extra = buildLinkpointExtraColors(palette, shaderPack)
            val look = LookResolver.resolve(shaderPack, scheme, extra)
            val (tileStyle, tilePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                role = ThemedSurfaceRole.TILE,
            )
            assertEquals("${shaderPack.key} tile shape must match look.tileShape", look.tileShape, tileStyle.shape)
            assertTrue("${shaderPack.key} shader backdrop must be active", tilePolicy.useShaderBackdrop)
            assertEquals("${shaderPack.key} shader surfaceColor must be Transparent", Color.Transparent, tilePolicy.surfaceColor)
            assertEquals("${shaderPack.key} shader tonalElevation must be 0.dp", 0.dp, tilePolicy.tonalElevation)
            assertEquals("${shaderPack.key} shader shadowElevation must be 0.dp", 0.dp, tilePolicy.shadowElevation)
        }
    }

    @Test
    fun themedClickableSurfaceRendersAcrossFlatBevelGlossAndFrostedPacksWithTargetsAndDimming() {
        val packs = listOf(
            LayoutPacks.BRUTALIST,
            LayoutPacks.LCARS,
            LayoutPacks.METRO,
            LayoutPacks.WIN95,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.LIQUID_GLASS,
        )
        val activePack = mutableStateOf(packs.first())
        val clickCount = mutableIntStateOf(0)
        var enabledContentColor = Color.Unspecified
        var disabledContentColor = Color.Unspecified
        var expectedTileShape: Shape? = null
        var observedChildFocusShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = activePack.value) {
                expectedTileShape = LocalLinkpointLook.current.tileShape
                androidx.compose.foundation.layout.Column {
                    ThemedClickableSurface(
                        onClick = { clickCount.intValue += 1 },
                        playInteractionSound = false,
                        modifier = Modifier.testTag("clickable_enabled"),
                    ) {
                        enabledContentColor = LocalContentColor.current
                        observedChildFocusShape = LocalFocusRingShape.current
                        Text("Enabled Tile")
                    }
                    ThemedClickableSurface(
                        onClick = { clickCount.intValue += 100 },
                        enabled = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("clickable_disabled"),
                    ) {
                        disabledContentColor = LocalContentColor.current
                        Text("Disabled Tile")
                    }
                }
            }
        }

        for ((index, pack) in packs.withIndex()) {
            composeRule.runOnIdle { activePack.value = pack }
            composeRule.waitForIdle()

            val enabledNode = composeRule.onNodeWithTag("clickable_enabled")
            val disabledNode = composeRule.onNodeWithTag("clickable_disabled")
            val _ = enabledNode.assertIsDisplayed()
            val _ = disabledNode.assertIsDisplayed()
            val _ = enabledNode.assertWidthIsAtLeast(48.dp)
            val _ = enabledNode.assertHeightIsAtLeast(48.dp)
            val _ = disabledNode.assertHeightIsAtLeast(48.dp)
            assertEquals("${pack.key} child focus shape must match tileShape", expectedTileShape, observedChildFocusShape)
            assertTrue(
                "${pack.key} disabled content alpha (${disabledContentColor.alpha}) must be < enabled (${enabledContentColor.alpha})",
                disabledContentColor.alpha < enabledContentColor.alpha,
            )

            val _ = enabledNode.performClick()
            composeRule.waitForIdle()
            assertEquals("${pack.key} enabled click must increment count", index + 1, clickCount.intValue)
        }
    }

    @Test
    fun semanticBorderColorUsesLookControlBorderWidthAndYieldsToExplicitBorder() {
        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.WIN95, LayoutPacks.LIQUID_GLASS, LayoutPacks.METRO)) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            val tint = scheme.primary

            val defaultStroke = look.borderStroke()
            assertEquals(look.controlBorderWidth, defaultStroke.width)
            assertEquals(androidx.compose.ui.graphics.SolidColor(look.controlBorder), defaultStroke.brush)

            val tintedStroke = look.borderStroke(tint)
            assertEquals(look.controlBorderWidth, tintedStroke.width)
            assertEquals(androidx.compose.ui.graphics.SolidColor(tint), tintedStroke.brush)

            val (surfaceStyle, surfacePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                borderColor = tint,
                useDefaultBorder = false,
            )
            assertEquals(tintedStroke, surfaceStyle.border)
            assertEquals(tintedStroke, surfacePolicy.surfaceBorder)

            val cardPolicy = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                borderColor = tint,
                useDefaultBorder = false,
            )
            assertEquals(tintedStroke, cardPolicy.surfaceBorder)

            val explicitOverride = look.borderStroke(scheme.error, width = 2.dp)
            val (_, overridePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                border = explicitOverride,
                borderColor = tint,
            )
            assertEquals(explicitOverride, overridePolicy.surfaceBorder)
        }
    }

    @Test
    fun tonalCardStyleZeroesTonalElevationWhilePreservingShadowElevationAndExplicitOverrides() {
        for (paletteKey in listOf("material_design", "material_design_dark")) {
            val palette = Palettes.byKey(paletteKey)
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE)
            val look = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, scheme, extra)

            assertEquals("$paletteKey M3 cardTonalElevation must be 0.dp", 0.dp, look.cardTonalElevation)
            assertEquals("$paletteKey M3 cardShadowElevation must remain 4.dp", 4.dp, look.cardShadowElevation)
            assertEquals("$paletteKey M3 cardBorder must remain null", null, look.cardBorder)

            val defaultCardPolicy = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
            )
            assertEquals("$paletteKey ThemedCard tonalElevation must default to 0.dp", 0.dp, defaultCardPolicy.tonalElevation)
            assertEquals("$paletteKey ThemedCard shadowElevation must remain 4.dp", 4.dp, defaultCardPolicy.shadowElevation)

            val overrideCardPolicy = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                tonalElevation = 2.dp,
            )
            assertEquals("$paletteKey ThemedCard explicit tonalElevation override must apply", 2.dp, overrideCardPolicy.tonalElevation)
            assertEquals("$paletteKey ThemedCard shadowElevation must remain 4.dp", 4.dp, overrideCardPolicy.shadowElevation)

            for (role in listOf(ThemedSurfaceRole.CARD, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.TILE, ThemedSurfaceRole.BADGE)) {
                val (style, policy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    role = role,
                )
                assertEquals("$paletteKey [$role] style tonalElevation must be 0.dp", 0.dp, style.tonalElevation)
                assertEquals("$paletteKey [$role] policy tonalElevation must be 0.dp", 0.dp, policy.tonalElevation)
                val expectedShadow = when (role) {
                    ThemedSurfaceRole.CARD, ThemedSurfaceRole.PANEL -> 4.dp
                    ThemedSurfaceRole.TILE, ThemedSurfaceRole.BADGE -> 0.dp
                }
                assertEquals("$paletteKey [$role] policy shadowElevation mismatch", expectedShadow, policy.shadowElevation)
            }

            // Explicit shadowElevation override must not leak into tonalElevation
            val (shadowOnlyStyle, shadowOnlyPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                role = ThemedSurfaceRole.CARD,
                shadowElevation = 2.dp,
            )
            assertEquals("$paletteKey shadow-only override must keep style tonalElevation 0.dp", 0.dp, shadowOnlyStyle.tonalElevation)
            assertEquals("$paletteKey shadow-only override must keep policy tonalElevation 0.dp", 0.dp, shadowOnlyPolicy.tonalElevation)
            assertEquals("$paletteKey shadow-only override must apply shadowElevation", 2.dp, shadowOnlyPolicy.shadowElevation)

            // Explicit tonalElevation override must be honored
            val (_, tonalOverridePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                role = ThemedSurfaceRole.CARD,
                tonalElevation = 3.dp,
            )
            assertEquals("$paletteKey explicit tonalElevation override must apply", 3.dp, tonalOverridePolicy.tonalElevation)
            assertEquals("$paletteKey explicit tonalElevation override must preserve shadowElevation", 4.dp, tonalOverridePolicy.shadowElevation)
        }

        // Non-tonal elevated packs must preserve existing tonal == shadow elevation behavior
        val nonTonalElevatedPacks = listOf(
            LayoutPacks.POLISHED to 4.dp,
            LayoutPacks.FRUTIGER_AERO to 4.dp,
            LayoutPacks.LIQUID_GLASS to 6.dp,
            LayoutPacks.SKEUOMORPH to 2.dp,
        )
        val defaultPalette = Palettes.byKey("ink")
        for ((pack, expectedElevation) in nonTonalElevatedPacks) {
            val scheme = buildLinkpointColorScheme(defaultPalette, pack)
            val extra = buildLinkpointExtraColors(defaultPalette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            assertEquals("${pack.key} cardTonalElevation must remain $expectedElevation", expectedElevation, look.cardTonalElevation)
            assertEquals("${pack.key} cardShadowElevation must remain $expectedElevation", expectedElevation, look.cardShadowElevation)
        }
    }
}
