package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.audio.SoundSourceOverrides
import app.linkpoint.core.chat.AutoReplaceEdit
import app.linkpoint.core.chat.MentionCandidate
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardIncidentDetail
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.QuickReplySendResult
import app.linkpoint.viewer.QuickReplyToastCandidate
import app.linkpoint.viewer.QuickReplyToastContext
import app.linkpoint.viewer.QuickReplyToastController
import app.linkpoint.viewer.QuickReplyToastKind
import app.linkpoint.viewer.SafeArrivalOverrideState
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.TryOnSessionState
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.ChatAutoReplaceController
import app.linkpoint.viewer.ui.ChatAutoReplaceUndoBanner
import app.linkpoint.viewer.ui.ChatComposerAssistController
import app.linkpoint.viewer.ui.ChatComposerAssistStrip
import app.linkpoint.viewer.ui.DecoratedScrollableShellRail
import app.linkpoint.viewer.ui.GriefGuardHudBanner
import app.linkpoint.viewer.ui.M3ExpressiveShell
import app.linkpoint.viewer.ui.M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG
import app.linkpoint.viewer.ui.MoreProfileCard
import app.linkpoint.viewer.ui.NavDestination
import app.linkpoint.viewer.ui.OutgoingTranslationPreviewState
import app.linkpoint.viewer.ui.OutgoingTranslationPreviewStrip
import app.linkpoint.viewer.ui.PrivacyShieldScreenshotBanner
import app.linkpoint.viewer.ui.RegionRestartCountdownBadge
import app.linkpoint.viewer.ui.SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG
import app.linkpoint.viewer.ui.SafeArrivalHudBanner
import app.linkpoint.viewer.ui.ShellBottomBarContainer
import app.linkpoint.viewer.ui.ShellChromeState
import app.linkpoint.viewer.ui.ShellTopBarFrame
import app.linkpoint.viewer.ui.SoundRadarQuickMutePopover
import app.linkpoint.viewer.ui.TryOnFloatingBar
import app.linkpoint.viewer.ui.ViewportGizmoOverlay
import app.linkpoint.viewer.ui.WorldCaptureStatusBanner
import app.linkpoint.viewer.ui.WorldChatBarBanners
import app.linkpoint.viewer.ui.WorldChatDictationStatusBanner
import app.linkpoint.viewer.ui.lens.VisualLensCropOverlay
import app.linkpoint.viewer.ui.resolveMoreHubChromeConfig
import app.linkpoint.viewer.ui.resolveShellChromeElevation
import app.linkpoint.viewer.ui.resolveWorldChatBarSurfaceConfig
import app.linkpoint.viewer.voice.DictationState
import app.linkpoint.viewer.world.shared.GizmoAxis
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.MeasurePinId
import app.linkpoint.viewer.world.shared.ProjectedAvatarSilhouette
import app.linkpoint.viewer.world.shared.ProjectedClearanceSpan
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedMeasurePin
import app.linkpoint.viewer.world.shared.ProjectedMeasureRuler
import app.linkpoint.viewer.world.shared.ProjectedMeasureState
import app.linkpoint.viewer.world.shared.ProjectedTerrainBrushRing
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
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedSurfaceOverlaysContractTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedSurfaceShadowElevationZeroesForShaderBackdropAndShadowPolicyNoneAcrossAllPacks() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            val expectedNonShader = if (look.overlayShadowPolicy == ShadowPolicy.NONE) 0.dp else 8.dp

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
                "${pack.key}: overlayShadowPolicy=${look.overlayShadowPolicy} non-shader shadowElevation mismatch",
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
            val expectedNonShader = if (look.overlayShadowPolicy == ShadowPolicy.NONE) 0.dp else 6.dp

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
                "${pack.key}: overlayShadowPolicy=${look.overlayShadowPolicy} non-shader tonalElevation mismatch",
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
        val flatNonePacks = listOf(
            LayoutPacks.TERMINAL,
            LayoutPacks.SWISS,
            LayoutPacks.BRUTALIST,
            LayoutPacks.LCARS,
            LayoutPacks.METRO,
        )
        for (pack in flatNonePacks) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            assertEquals("${pack.key} overlayShadowPolicy must be NONE", ShadowPolicy.NONE, look.overlayShadowPolicy)
            assertEquals("${pack.key} cardElevation must be 0.dp", 0.dp, look.cardElevation)

            for (role in ThemedSurfaceRole.entries) {
                val directStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = role,
                    elevation = 6.dp,
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp,
                )
                assertEquals("${pack.key} [$role] direct style tonalElevation must be 0.dp", 0.dp, directStyle.tonalElevation)
                assertEquals("${pack.key} [$role] direct style shadowElevation must be 0.dp", 0.dp, directStyle.shadowElevation)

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
            // Disabled content is dimmed by blending opaque toward the
            // backdrop with a WCAG contrast floor (alpha stays 1f), so
            // dimming shows as colour movement, not alpha loss.
            val disabledColorShift = abs(disabledContentColor.red - enabledContentColor.red) +
                abs(disabledContentColor.green - enabledContentColor.green) +
                abs(disabledContentColor.blue - enabledContentColor.blue)
            assertTrue(
                "${pack.key} disabled content alpha (${disabledContentColor.alpha}) must not exceed enabled (${enabledContentColor.alpha})",
                disabledContentColor.alpha <= enabledContentColor.alpha,
            )
            assertTrue(
                "${pack.key} disabled content must be dimmed from enabled (shift=$disabledColorShift)",
                disabledColorShift > 0.01f || disabledContentColor.alpha < enabledContentColor.alpha,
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
            if (look.surfaceTreatment == SurfaceTreatment.FROSTED && surfacePolicy.useShaderBackdrop) {
                assertEquals(null, surfacePolicy.surfaceBorder)
                assertEquals(tint, surfacePolicy.frostedRimBorderColor)
                assertEquals(look.controlBorderWidth, surfacePolicy.frostedRimBorderWidth)
            } else {
                assertEquals(tintedStroke, surfacePolicy.surfaceBorder)
            }

            val cardPolicy = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                borderColor = tint,
                useDefaultBorder = false,
            )
            if (look.surfaceTreatment == SurfaceTreatment.FROSTED && cardPolicy.useShaderBackdrop) {
                assertEquals(null, cardPolicy.surfaceBorder)
                assertEquals(tint, cardPolicy.frostedRimBorderColor)
                assertEquals(look.controlBorderWidth, cardPolicy.frostedRimBorderWidth)
            } else {
                assertEquals(tintedStroke, cardPolicy.surfaceBorder)
            }

            val explicitOverride = look.borderStroke(scheme.error, width = 2.dp)
            val (_, overridePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                border = explicitOverride,
                borderColor = tint,
            )
            if (pack.look.card == CardStyle.FLAT || LookResolver.isSharpBevel(look)) {
                assertEquals(null, overridePolicy.surfaceBorder)
            } else if (look.surfaceTreatment == SurfaceTreatment.FROSTED && overridePolicy.useShaderBackdrop) {
                assertEquals(null, overridePolicy.surfaceBorder)
                assertEquals(scheme.error, overridePolicy.frostedRimBorderColor)
                assertEquals(2.dp, overridePolicy.frostedRimBorderWidth)
            } else {
                assertEquals(explicitOverride, overridePolicy.surfaceBorder)
            }

            val (_, fallbackOverridePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
                border = explicitOverride,
                borderColor = tint,
            )
            if (pack.look.card == CardStyle.FLAT || LookResolver.isSharpBevel(look)) {
                assertEquals(null, fallbackOverridePolicy.surfaceBorder)
                val (_, optOutOverridePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    border = explicitOverride,
                    borderColor = tint,
                    useDefaultBorder = false,
                )
                assertEquals(explicitOverride, optOutOverridePolicy.surfaceBorder)
            } else {
                assertEquals(explicitOverride, fallbackOverridePolicy.surfaceBorder)
            }
        }
    }

    @Test
    fun sharpBevelPacksSuppressFlatBordersWhileSkeuomorphRetainsThemAcrossAll64Palettes() {
        assertTrue(LookResolver.isSharpBevel(LayoutPacks.WIN95))
        assertTrue(LookResolver.isSharpBevel(LayoutPacks.WINAMP))
        assertFalse(LookResolver.isSharpBevel(LayoutPacks.SKEUOMORPH))

        val typography = Typography()
        for (palette in Palettes.ALL) {
            for (sharpPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
                val tag = "${palette.key} x ${sharpPack.key}"
                val scheme = buildLinkpointColorScheme(palette, sharpPack)
                val extra = buildLinkpointExtraColors(palette, sharpPack)
                val look = LookResolver.resolve(sharpPack, scheme, extra)

                assertEquals("$tag surfaceTreatment must stay BEVEL", SurfaceTreatment.BEVEL, look.surfaceTreatment)
                assertNull("$tag cardBorder must be null for sharp bevel", look.cardBorder)
                assertNull("$tag panelBorder must be null for sharp bevel", look.panelBorder)

                for (role in ThemedSurfaceRole.entries) {
                    val (surfaceStyle, surfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = role,
                    )
                    assertNull("$tag ThemedSurface[$role] style border must be null", surfaceStyle.border)
                    assertNull("$tag ThemedSurface[$role] policy border must be null", surfacePolicy.surfaceBorder)
                }

                val cardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                )
                assertNull("$tag ThemedCard border must be null", cardPolicy.surfaceBorder)

                val (dropdownStyle, dropdownPolicy) = resolveThemedDropdownSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                )
                assertNull("$tag ThemedDropdownMenu style border must be null", dropdownStyle.border)
                assertNull("$tag ThemedDropdownMenu policy border must be null", dropdownPolicy.surfaceBorder)

                val modalTokens = modalChromeTokens(
                    pack = sharpPack,
                    accentColor = scheme.primary,
                    colorScheme = scheme,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                )
                assertNull("$tag ThemedDialog border must match panelBorder (null)", modalTokens.border)

                val panelStyle = panelChromeStyle(
                    pack = sharpPack,
                    accentColor = scheme.primary,
                    colorScheme = scheme,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                )
                assertNull("$tag ThemedToolChrome border must match panelBorder (null)", panelStyle.border)
            }

            val skeuoTag = "${palette.key} x ${LayoutPacks.SKEUOMORPH.key}"
            val skeuoScheme = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
            val skeuoExtra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
            val skeuoLook = LookResolver.resolve(LayoutPacks.SKEUOMORPH, skeuoScheme, skeuoExtra)

            assertEquals("$skeuoTag surfaceTreatment must stay BEVEL", SurfaceTreatment.BEVEL, skeuoLook.surfaceTreatment)
            assertNotNull("$skeuoTag cardBorder must be non-null", skeuoLook.cardBorder)
            assertNotNull("$skeuoTag panelBorder must be non-null", skeuoLook.panelBorder)
            assertEquals("$skeuoTag cardBorder width must be 1.dp", 1.dp, skeuoLook.cardBorder?.width)

            val (_, skeuoSurfacePolicy) = resolveThemedSurfacePolicy(
                look = skeuoLook,
                colorScheme = skeuoScheme,
                glassEnabled = true,
            )
            assertEquals("$skeuoTag ThemedSurface must keep cardBorder", skeuoLook.cardBorder, skeuoSurfacePolicy.surfaceBorder)

            val skeuoCardPolicy = resolveThemedCardSurfacePolicy(
                look = skeuoLook,
                colorScheme = skeuoScheme,
                glassEnabled = true,
            )
            assertEquals("$skeuoTag ThemedCard must keep cardBorder", skeuoLook.cardBorder, skeuoCardPolicy.surfaceBorder)

            val (_, skeuoDropdownPolicy) = resolveThemedDropdownSurfacePolicy(
                look = skeuoLook,
                colorScheme = skeuoScheme,
                glassEnabled = true,
            )
            assertEquals("$skeuoTag ThemedDropdownMenu must keep panelBorder", skeuoLook.panelBorder, skeuoDropdownPolicy.surfaceBorder)

            val skeuoModal = modalChromeTokens(
                pack = LayoutPacks.SKEUOMORPH,
                accentColor = skeuoScheme.primary,
                colorScheme = skeuoScheme,
                typography = typography,
                extra = skeuoExtra,
                resolvedLook = skeuoLook,
            )
            assertEquals("$skeuoTag ThemedDialog must match panelBorder", skeuoLook.panelBorder, skeuoModal.border)

            val skeuoPanel = panelChromeStyle(
                pack = LayoutPacks.SKEUOMORPH,
                accentColor = skeuoScheme.primary,
                colorScheme = skeuoScheme,
                typography = typography,
                extra = skeuoExtra,
                resolvedLook = skeuoLook,
            )
            assertEquals("$skeuoTag ThemedToolChrome must match panelBorder", skeuoLook.panelBorder, skeuoPanel.border)
        }
    }

    @Test
    fun bevel3DFramePreservesRequestedStrokeWidthAndExplicitDoubleBevel() {
        val raised2dpElements = mutableListOf<Modifier.Element>()
        Modifier.bevel3DFrame(raised = true, thickness = 2.dp).foldIn(Unit) { _, element ->
            raised2dpElements += element
        }
        val raised2dp = raised2dpElements.single() as Bevel3DFrameElement
        assertFalse(raised2dp.sunken)
        assertFalse(raised2dp.doubleBevel)
        assertEquals(2.dp, raised2dp.strokeWidth)

        val raised2dpDoubleElements = mutableListOf<Modifier.Element>()
        Modifier.bevel3DFrame(raised = true, thickness = 2.dp, doubleBevel = true).foldIn(Unit) { _, element ->
            raised2dpDoubleElements += element
        }
        val raised2dpDouble = raised2dpDoubleElements.single() as Bevel3DFrameElement
        assertFalse(raised2dpDouble.sunken)
        assertTrue(raised2dpDouble.doubleBevel)
        assertEquals(2.dp, raised2dpDouble.strokeWidth)

        val sunken15dpElements = mutableListOf<Modifier.Element>()
        Modifier.bevel3DFrame(raised = false, thickness = 1.5.dp).foldIn(Unit) { _, element ->
            sunken15dpElements += element
        }
        val sunken15dp = sunken15dpElements.single() as Bevel3DFrameElement
        assertTrue(sunken15dp.sunken)
        assertFalse(sunken15dp.doubleBevel)
        assertEquals(1.5.dp, sunken15dp.strokeWidth)
    }

    @Test
    fun themedSurfaceTreatmentSkipsGlossyGradientForSharpBevelsAndRetainsItForSkeuomorph() {
        val palette = Palettes.ALL.first()
        val win95Scheme = buildLinkpointColorScheme(palette, LayoutPacks.WIN95)
        val win95Extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95)
        val sharpElements = mutableListOf<Modifier.Element>()
        Modifier.themedSurfaceTreatment(
            surfaceTreatment = SurfaceTreatment.BEVEL,
            resolvedContainer = win95Scheme.surfaceContainer,
            isLight = win95Extra.isLight,
            colorScheme = win95Scheme,
            cornerRadius = 0.dp,
            bevelThickness = 2.dp,
            glassEnabled = true,
            useShaderBackdrop = false,
            isSharpBevel = true,
        ).foldIn(Unit) { _, element ->
            sharpElements += element
        }
        assertEquals("Sharp bevel must apply only bevel3DFrame without drawBehind sheen", 1, sharpElements.size)
        val sharpBevel = sharpElements.single() as Bevel3DFrameElement
        assertFalse(sharpBevel.sunken)
        assertTrue(sharpBevel.doubleBevel)
        assertEquals(2.dp, sharpBevel.strokeWidth)

        val skeuoScheme = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
        val skeuoExtra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
        val roundedElements = mutableListOf<Modifier.Element>()
        Modifier.themedSurfaceTreatment(
            surfaceTreatment = SurfaceTreatment.BEVEL,
            resolvedContainer = skeuoScheme.surfaceContainer,
            isLight = skeuoExtra.isLight,
            colorScheme = skeuoScheme,
            cornerRadius = 12.dp,
            bevelThickness = 1.5.dp,
            glassEnabled = true,
            useShaderBackdrop = false,
            isSharpBevel = false,
        ).foldIn(Unit) { _, element ->
            roundedElements += element
        }
        assertEquals("Rounded Skeuomorph bevel must apply RoundedTactileBevelElement", 1, roundedElements.size)
        val roundedBevel = roundedElements.single() as RoundedTactileBevelElement
        assertTrue(roundedBevel.raised)
        assertEquals(12.dp, roundedBevel.cornerRadius)
        assertEquals(12.dp, roundedBevel.bottomCornerRadius)
        assertFalse(roundedBevel.drawRim)

        val win95ChromeElements = mutableListOf<Modifier.Element>()
        Modifier.themedChromeSurfaceDecoration(
            pack = LayoutPacks.WIN95,
            accentColor = win95Scheme.primary,
            colorScheme = win95Scheme,
        ).foldIn(Unit) { _, element ->
            win95ChromeElements += element
        }
        assertTrue(
            "Win95 chrome must retain sharp Bevel3DFrameElement",
            win95ChromeElements.single() is Bevel3DFrameElement,
        )

        val skeuoSheetChromeElements = mutableListOf<Modifier.Element>()
        Modifier.themedChromeSurfaceDecoration(
            pack = LayoutPacks.SKEUOMORPH,
            accentColor = skeuoScheme.primary,
            colorScheme = skeuoScheme,
            bottomCornerRadius = 0.dp,
            drawRim = false,
        ).foldIn(Unit) { _, element ->
            skeuoSheetChromeElements += element
        }
        val skeuoSheetBevel = skeuoSheetChromeElements.single() as RoundedTactileBevelElement
        assertEquals(LayoutPacks.SKEUOMORPH.cornerLarge, skeuoSheetBevel.cornerRadius)
        assertEquals(0.dp, skeuoSheetBevel.bottomCornerRadius)
        assertTrue(skeuoSheetBevel.raised)
        assertFalse(skeuoSheetBevel.drawRim)
        assertTrue(skeuoSheetBevel.omitBottomEdgeWhenFlat)
    }

    @Test
    fun bevelSurfacesAndDropdownsRenderCleanlyAcrossWin95WinampAndSkeuomorph() {
        val packs = listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP, LayoutPacks.SKEUOMORPH)
        val activePack = mutableStateOf(packs.first())
        val menuExpanded = mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack.value) {
                Column {
                    ThemedSurface(
                        role = ThemedSurfaceRole.PANEL,
                        modifier = Modifier.testTag("bevel_panel_surface"),
                    ) {
                        Text("Panel Surface")
                    }
                    ThemedCard(
                        modifier = Modifier.testTag("bevel_card_surface"),
                    ) {
                        Text("Card Surface")
                    }
                    Box {
                        ThemedDropdownMenu(
                            expanded = menuExpanded.value,
                            onDismissRequest = { menuExpanded.value = false },
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text("Menu Action") },
                                onClick = { menuExpanded.value = false },
                                modifier = Modifier.testTag("bevel_dropdown_item"),
                            )
                        }
                    }
                }
            }
        }

        for (pack in packs) {
            composeRule.runOnIdle {
                activePack.value = pack
                menuExpanded.value = true
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("bevel_panel_surface").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("bevel_card_surface").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("bevel_dropdown_item").assertIsDisplayed()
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

            for (role in ThemedSurfaceRole.entries) {
                val (style, policy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    role = role,
                )
                assertEquals("$paletteKey [$role] style tonalElevation must be 0.dp", 0.dp, style.tonalElevation)
                assertEquals("$paletteKey [$role] policy tonalElevation must be 0.dp", 0.dp, policy.tonalElevation)
                val expectedShadow = when (role) {
                    ThemedSurfaceRole.CARD, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY -> 4.dp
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
            LayoutPacks.ORBITAL to 8.dp,
            LayoutPacks.PSP_XMB to 4.dp,
            LayoutPacks.MAC_AQUA to 4.dp,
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

    @Test
    fun frutigerAeroThemedSurfaceSuppressesShaderRimWhenBorderedAndRetainsSingleRimWhenUnbordered() {
        val palette = Palettes.byKey("ink")
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO)
        val look = LookResolver.resolve(LayoutPacks.FRUTIGER_AERO, scheme, extra)
        val explicitBorder = BorderStroke(1.dp, Color(0xFF00FF00))

        assertEquals(NavChrome.FRUTIGER_AERO, LayoutPacks.FRUTIGER_AERO.navChrome)
        assertEquals(SurfaceTreatment.GLOSS, look.surfaceTreatment)

        val (_, borderedPolicy) = resolveThemedSurfacePolicy(
            look = look,
            colorScheme = scheme,
            glassEnabled = true,
            border = explicitBorder,
        )
        assertTrue("Bordered Frutiger Aero surface must keep shader backdrop", borderedPolicy.useShaderBackdrop)
        assertEquals("Bordered Frutiger Aero surface must keep caller border", explicitBorder, borderedPolicy.surfaceBorder)

        val (_, unborderedPolicy) = resolveThemedSurfacePolicy(
            look = look,
            colorScheme = scheme,
            glassEnabled = true,
            useDefaultBorder = false,
        )
        assertTrue("Unbordered Frutiger Aero surface must keep shader backdrop", unborderedPolicy.useShaderBackdrop)
        assertNull("Unbordered Frutiger Aero surface must have null surfaceBorder", unborderedPolicy.surfaceBorder)

        val outerBackdrop = Color(0xFFFF00FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = palette, layout = LayoutPacks.FRUTIGER_AERO) {
                    val cs = MaterialTheme.colorScheme
                    Row(modifier = Modifier.background(outerBackdrop)) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.GLOSS,
                                    resolvedContainer = cs.surfaceContainer,
                                    isLight = extra.isLight,
                                    colorScheme = cs,
                                    cornerRadius = 12.dp,
                                    bevelThickness = 0.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = true,
                                    drawRim = false,
                                )
                                .testTag("aero_treatment_no_rim"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.GLOSS,
                                    resolvedContainer = cs.surfaceContainer,
                                    isLight = extra.isLight,
                                    colorScheme = cs,
                                    cornerRadius = 12.dp,
                                    bevelThickness = 0.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = true,
                                    drawRim = true,
                                )
                                .testTag("aero_treatment_with_rim"),
                        )
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = cs.surfaceContainer,
                            border = explicitBorder,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("aero_surface_bordered"),
                        ) {}
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("aero_surface_unbordered"),
                        ) {}
                    }
                }
            }
        }

        val noRimBitmap = captureNodeBitmap(rootView, "aero_treatment_no_rim")
        val withRimBitmap = captureNodeBitmap(rootView, "aero_treatment_with_rim")
        val borderedBitmap = captureNodeBitmap(rootView, "aero_surface_bordered")
        val unborderedBitmap = captureNodeBitmap(rootView, "aero_surface_unbordered")

        // Direct themedSurfaceTreatment: drawRim=true paints outer rim at y=0 & inner highlight at y=1; drawRim=false omits both.
        assertColorsDiffer(
            "drawRim=true must paint Aero outer rim at top edge y=0 compared to drawRim=false",
            noRimBitmap.pixelColor(32, 0),
            withRimBitmap.pixelColor(32, 0),
        )
        assertColorsDiffer(
            "drawRim=true must paint Aero inner highlight at y=1 compared to drawRim=false",
            noRimBitmap.pixelColor(32, 1),
            withRimBitmap.pixelColor(32, 1),
        )
        assertColorClose(
            "drawRim=false and drawRim=true must share the same interior glossy fill at y=10",
            noRimBitmap.pixelColor(32, 10),
            withRimBitmap.pixelColor(32, 10),
        )

        // Bordered ThemedSurface: outer edge y=0 is the explicit Compose border, and y=1 matches drawRim=false (no Aero inner highlight / duplicate rim).
        assertColorClose(
            "Bordered ThemedSurface top edge y=0 must paint only the explicit green Compose border",
            Color(0xFF00FF00),
            borderedBitmap.pixelColor(32, 0),
        )
        assertColorClose(
            "Bordered ThemedSurface y=1 must match drawRim=false gloss fill with no duplicate Aero inner rim",
            noRimBitmap.pixelColor(32, 1),
            borderedBitmap.pixelColor(32, 1),
        )
        assertColorsDiffer(
            "Bordered ThemedSurface y=1 must not paint the drawRim=true Aero inner highlight",
            withRimBitmap.pixelColor(32, 1),
            borderedBitmap.pixelColor(32, 1),
        )

        // Unbordered ThemedSurface: retains the single Aero outer rim and inner highlight.
        assertColorClose(
            "Unbordered ThemedSurface top edge y=0 must retain the single Aero outer rim",
            withRimBitmap.pixelColor(32, 0),
            unborderedBitmap.pixelColor(32, 0),
        )
        assertColorClose(
            "Unbordered ThemedSurface y=1 must retain the Aero inner highlight",
            withRimBitmap.pixelColor(32, 1),
            unborderedBitmap.pixelColor(32, 1),
        )
    }

    @Test
    fun frutigerAeroThemedSurfacePropagatesAsymmetricCornerRadiiToGlossShader() {
        assertNull("RectangleShape must return null asymmetric radii", resolveThemedSurfaceCornerRadii(RectangleShape))
        assertNull("Uniform RoundedCornerShape must return null asymmetric radii", resolveThemedSurfaceCornerRadii(RoundedCornerShape(14.dp)))
        assertNull("CircleShape must return null asymmetric radii", resolveThemedSurfaceCornerRadii(CircleShape))

        val topRoundedSheetShape = RoundedCornerShape(
            topStart = 20.dp,
            topEnd = 20.dp,
            bottomEnd = 0.dp,
            bottomStart = 0.dp,
        )
        assertEquals(
            SurfaceCornerRadii(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            resolveThemedSurfaceCornerRadii(topRoundedSheetShape),
        )

        val trailingSideSheetShape = RoundedCornerShape(
            topStart = 18.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 18.dp,
        )
        assertEquals(
            SurfaceCornerRadii(topStart = 18.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 18.dp),
            resolveThemedSurfaceCornerRadii(trailingSideSheetShape),
        )

        val outerBackdrop = Color(0xFFFF00FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.FRUTIGER_AERO) {
                    val cs = MaterialTheme.colorScheme
                    Row(modifier = Modifier.background(outerBackdrop)) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = topRoundedSheetShape,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("aero_top_rounded_sheet"),
                        ) {}
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = trailingSideSheetShape,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("aero_trailing_side_sheet"),
                        ) {}
                    }
                }
            }
        }

        val topRoundedBitmap = captureNodeBitmap(rootView, "aero_top_rounded_sheet")
        assertColorClose(
            "Top-rounded Aero sheet must leave top-left outside rounded arc as backdrop",
            outerBackdrop,
            topRoundedBitmap.pixelColor(0, 0),
        )
        assertColorClose(
            "Top-rounded Aero sheet must leave top-right outside rounded arc as backdrop",
            outerBackdrop,
            topRoundedBitmap.pixelColor(63, 0),
        )
        assertColorsDiffer(
            "Top-rounded Aero sheet must fill square bottom-left corner without rounding it off",
            outerBackdrop,
            topRoundedBitmap.pixelColor(0, 63),
        )
        assertColorsDiffer(
            "Top-rounded Aero sheet must fill square bottom-right corner without rounding it off",
            outerBackdrop,
            topRoundedBitmap.pixelColor(63, 63),
        )

        val sideSheetBitmap = captureNodeBitmap(rootView, "aero_trailing_side_sheet")
        assertColorClose(
            "Trailing Aero side sheet must leave top-left outside rounded arc as backdrop",
            outerBackdrop,
            sideSheetBitmap.pixelColor(0, 0),
        )
        assertColorClose(
            "Trailing Aero side sheet must leave bottom-left outside rounded arc as backdrop",
            outerBackdrop,
            sideSheetBitmap.pixelColor(0, 63),
        )
        assertColorsDiffer(
            "Trailing Aero side sheet must fill square top-right corner",
            outerBackdrop,
            sideSheetBitmap.pixelColor(63, 0),
        )
        assertColorsDiffer(
            "Trailing Aero side sheet must fill square bottom-right corner",
            outerBackdrop,
            sideSheetBitmap.pixelColor(63, 63),
        )
    }

    @Test
    fun frutigerAeroTeleportCardAndFocusedWorldChatBarAvoidDuplicateRims() {
        val palette = Palettes.byKey("ink")
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO)
        val look = LookResolver.resolve(LayoutPacks.FRUTIGER_AERO, scheme, extra)

        val unfocusedChatBar = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.FRUTIGER_AERO,
            look = look,
            inputFocused = false,
            glassEnabled = true,
        )
        val focusedChatBar = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.FRUTIGER_AERO,
            look = look,
            inputFocused = true,
            glassEnabled = true,
        )
        assertNull("Unfocused Frutiger Aero WorldChatBar must omit Compose border to use single Aero rim", unfocusedChatBar.border)
        assertNotNull("Focused Frutiger Aero WorldChatBar must supply focused Compose border", focusedChatBar.border)
        assertTrue("Focused Frutiger Aero WorldChatBar must keep surface treatment enabled", focusedChatBar.applySurfaceTreatment)

        lateinit var rootView: View
        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = palette, layout = LayoutPacks.FRUTIGER_AERO) {
                    val cs = MaterialTheme.colorScheme
                    val activeLook = LocalLinkpointLook.current
                    Row {
                        // Reference drawRim=false gloss fill for TeleportScreen card containerColor
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.GLOSS,
                                    resolvedContainer = cs.surfaceContainer,
                                    isLight = extra.isLight,
                                    colorScheme = cs,
                                    cornerRadius = LayoutPacks.FRUTIGER_AERO.cornerMedium,
                                    bevelThickness = 0.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = true,
                                    drawRim = false,
                                )
                                .testTag("teleport_ref_no_rim"),
                        )
                        // Exact TeleportScreen card pattern (TeleportScreen.kt:L699-L707)
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            shape = activeLook.cardShape,
                            containerColor = cs.surfaceContainer,
                            border = activeLook.borderStroke(cs.outlineVariant),
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("teleport_aero_card"),
                        ) {}
                        // Reference drawRim=false & drawRim=true gloss fill for WorldChatBar containerColor
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.GLOSS,
                                    resolvedContainer = focusedChatBar.containerColor,
                                    isLight = extra.isLight,
                                    colorScheme = cs,
                                    cornerRadius = LayoutPacks.FRUTIGER_AERO.cornerLarge,
                                    bevelThickness = 0.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = true,
                                    drawRim = false,
                                )
                                .testTag("chatbar_ref_no_rim"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.GLOSS,
                                    resolvedContainer = unfocusedChatBar.containerColor,
                                    isLight = extra.isLight,
                                    colorScheme = cs,
                                    cornerRadius = LayoutPacks.FRUTIGER_AERO.cornerLarge,
                                    bevelThickness = 0.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = true,
                                    drawRim = true,
                                )
                                .testTag("chatbar_ref_with_rim"),
                        )
                        // Focused Frutiger Aero WorldChatBar surface
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = focusedChatBar.shape,
                            containerColor = focusedChatBar.containerColor,
                            border = focusedChatBar.border,
                            applySurfaceTreatment = focusedChatBar.applySurfaceTreatment,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("chatbar_aero_focused"),
                        ) {}
                        // Unfocused Frutiger Aero WorldChatBar surface
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = unfocusedChatBar.shape,
                            containerColor = unfocusedChatBar.containerColor,
                            border = unfocusedChatBar.border,
                            useDefaultBorder = false,
                            applySurfaceTreatment = unfocusedChatBar.applySurfaceTreatment,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("chatbar_aero_unfocused"),
                        ) {}
                    }
                }
            }
        }

        val teleportRefNoRim = captureNodeBitmap(rootView, "teleport_ref_no_rim")
        val teleportCard = captureNodeBitmap(rootView, "teleport_aero_card")
        assertColorClose(
            "TeleportScreen Aero card y=1 must match drawRim=false gloss fill (no duplicate inner rim)",
            teleportRefNoRim.pixelColor(32, 1),
            teleportCard.pixelColor(32, 1),
        )

        val chatBarRefNoRim = captureNodeBitmap(rootView, "chatbar_ref_no_rim")
        val chatBarRefWithRim = captureNodeBitmap(rootView, "chatbar_ref_with_rim")
        val chatBarFocused = captureNodeBitmap(rootView, "chatbar_aero_focused")
        val chatBarUnfocused = captureNodeBitmap(rootView, "chatbar_aero_unfocused")

        assertColorClose(
            "Focused Frutiger Aero WorldChatBar y=1 must match drawRim=false gloss fill (no duplicate rim)",
            chatBarRefNoRim.pixelColor(32, 1),
            chatBarFocused.pixelColor(32, 1),
        )
        assertColorsDiffer(
            "Focused Frutiger Aero WorldChatBar y=1 must suppress the drawRim=true inner highlight",
            chatBarRefWithRim.pixelColor(32, 1),
            chatBarFocused.pixelColor(32, 1),
        )
        assertColorClose(
            "Unfocused Frutiger Aero WorldChatBar y=0 must retain its single Aero outer rim",
            chatBarRefWithRim.pixelColor(32, 0),
            chatBarUnfocused.pixelColor(32, 0),
        )
    }

    @Test
    fun frostedThemedSurfaceTreatmentForwardsDrawRimAndSuppressesDoubleBorder() {
        val outerBackdrop = Color(0xFFFF00FF)
        val explicitBorder = BorderStroke(
            width = 1.dp,
            brush = Brush.horizontalGradient(listOf(Color(0xFF00FF00), Color(0xFF00FF00))),
        )
        val distinctFrostedRim = Color(0xFF00E5FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.POLISHED) {
                    val cs = MaterialTheme.colorScheme
                    val extra = buildLinkpointExtraColors(Palettes.byKey("ink"), LayoutPacks.POLISHED)
                    Row(modifier = Modifier.background(outerBackdrop)) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.FROSTED,
                                    resolvedContainer = cs.surfaceContainer,
                                    isLight = extra.isLight,
                                    colorScheme = cs,
                                    cornerRadius = 16.dp,
                                    bevelThickness = 0.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = true,
                                    frostedRimBorderColor = distinctFrostedRim,
                                    drawRim = false,
                                )
                                .testTag("frosted_treatment_no_rim"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.FROSTED,
                                    resolvedContainer = cs.surfaceContainer,
                                    isLight = extra.isLight,
                                    colorScheme = cs,
                                    cornerRadius = 16.dp,
                                    bevelThickness = 0.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = true,
                                    frostedRimBorderColor = distinctFrostedRim,
                                    drawRim = true,
                                )
                                .testTag("frosted_treatment_with_rim"),
                        )
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = cs.surfaceContainer,
                            border = explicitBorder,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("frosted_surface_bordered"),
                        ) {}
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("frosted_surface_unbordered"),
                        ) {}
                    }
                }
            }
        }

        val noRimBitmap = captureNodeBitmap(rootView, "frosted_treatment_no_rim")
        val withRimBitmap = captureNodeBitmap(rootView, "frosted_treatment_with_rim")
        val borderedBitmap = captureNodeBitmap(rootView, "frosted_surface_bordered")
        val unborderedBitmap = captureNodeBitmap(rootView, "frosted_surface_unbordered")

        assertColorsDiffer(
            "FROSTED drawRim=true must paint frosted outer rim at top edge y=0 compared to drawRim=false",
            noRimBitmap.pixelColor(32, 0),
            withRimBitmap.pixelColor(32, 0),
        )
        assertColorClose(
            "FROSTED drawRim=false and drawRim=true must share the same interior frosted fill at y=16",
            noRimBitmap.pixelColor(32, 16),
            withRimBitmap.pixelColor(32, 16),
        )
        assertColorClose(
            "Bordered POLISHED ThemedSurface top edge y=0 must paint only the explicit green Compose border",
            Color(0xFF00FF00),
            borderedBitmap.pixelColor(32, 0),
        )
        assertColorClose(
            "Bordered POLISHED ThemedSurface interior y=16 must match unbordered frosted fill",
            unborderedBitmap.pixelColor(32, 16),
            borderedBitmap.pixelColor(32, 16),
        )
    }

    @Test
    fun polishedFrostedThemedSurfacePropagatesAsymmetricCornerRadii() {
        val topRoundedSheetShape = RoundedCornerShape(
            topStart = 20.dp,
            topEnd = 20.dp,
            bottomEnd = 0.dp,
            bottomStart = 0.dp,
        )
        val trailingSideSheetShape = RoundedCornerShape(
            topStart = 18.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 18.dp,
        )
        val outerBackdrop = Color(0xFFFF00FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.POLISHED) {
                    val cs = MaterialTheme.colorScheme
                    Row(modifier = Modifier.background(outerBackdrop)) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = topRoundedSheetShape,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("frosted_top_rounded_sheet"),
                        ) {}
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = trailingSideSheetShape,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("frosted_trailing_side_sheet"),
                        ) {}
                    }
                }
            }
        }

        val topRoundedBitmap = captureNodeBitmap(rootView, "frosted_top_rounded_sheet")
        assertColorClose(
            "Top-rounded POLISHED sheet must leave top-left outside rounded arc as backdrop",
            outerBackdrop,
            topRoundedBitmap.pixelColor(0, 0),
        )
        assertColorClose(
            "Top-rounded POLISHED sheet must leave top-right outside rounded arc as backdrop",
            outerBackdrop,
            topRoundedBitmap.pixelColor(63, 0),
        )
        assertColorsDiffer(
            "Top-rounded POLISHED sheet must fill square bottom-left corner without rounding it off",
            outerBackdrop,
            topRoundedBitmap.pixelColor(0, 63),
        )
        assertColorsDiffer(
            "Top-rounded POLISHED sheet must fill square bottom-right corner without rounding it off",
            outerBackdrop,
            topRoundedBitmap.pixelColor(63, 63),
        )

        val sideSheetBitmap = captureNodeBitmap(rootView, "frosted_trailing_side_sheet")
        assertColorClose(
            "Trailing POLISHED side sheet must leave top-left outside rounded arc as backdrop",
            outerBackdrop,
            sideSheetBitmap.pixelColor(0, 0),
        )
        assertColorsDiffer(
            "Trailing POLISHED side sheet must fill square top-right corner without rounding it off",
            outerBackdrop,
            sideSheetBitmap.pixelColor(63, 0),
        )
        assertColorsDiffer(
            "Trailing POLISHED side sheet must fill square bottom-right corner without rounding it off",
            outerBackdrop,
            sideSheetBitmap.pixelColor(63, 63),
        )
        assertColorClose(
            "Trailing POLISHED side sheet must leave bottom-left outside rounded arc as backdrop",
            outerBackdrop,
            sideSheetBitmap.pixelColor(0, 63),
        )
    }

    @Test
    fun resolveThemedSurfaceUniformCornerRadiusExtractsSymmetricShapesAndHonorsOverrideInThemedSurface() {
        assertEquals(0.dp, resolveThemedSurfaceUniformCornerRadius(RectangleShape))
        assertEquals(999.dp, resolveThemedSurfaceUniformCornerRadius(CircleShape))
        assertEquals(10.dp, resolveThemedSurfaceUniformCornerRadius(RoundedCornerShape(10.dp)))
        assertEquals(999.dp, resolveThemedSurfaceUniformCornerRadius(RoundedCornerShape(999.dp)))
        assertNull(
            "Asymmetric RoundedCornerShape must return null uniform radius",
            resolveThemedSurfaceUniformCornerRadius(
                RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            ),
        )
        assertEquals(8.dp, resolveThemedSurfaceUniformCornerRadius(CutCornerShape(8.dp)))
        assertNull(
            "Non-CornerBasedShape must return null uniform radius",
            resolveThemedSurfaceUniformCornerRadius(GenericShape { _, _ -> }),
        )

        val palette = Palettes.byKey("ink")
        val polishedPack = LayoutPacks.POLISHED
        val polishedLook = LookResolver.resolve(
            polishedPack,
            buildLinkpointColorScheme(palette, polishedPack),
            buildLinkpointExtraColors(palette, polishedPack),
        )
        assertEquals(10.dp, resolveThemedSurfaceUniformCornerRadius(polishedLook.buttonShape))
        assertEquals(999.dp, resolveThemedSurfaceUniformCornerRadius(polishedLook.chipShape))
        assertEquals(22.dp, resolveThemedSurfaceUniformCornerRadius(polishedLook.panelShape))
        assertEquals(10.dp, resolveThemedSurfaceUniformCornerRadius(polishedLook.inputShape))

        val outerBackdrop = Color(0xFFFF00FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = palette, layout = polishedPack) {
                    val cs = MaterialTheme.colorScheme
                    val look = LocalLinkpointLook.current
                    Row(modifier = Modifier.background(outerBackdrop)) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = look.inputShape,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("polished_panel_input_shape"),
                        ) {}
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("polished_panel_default_shape"),
                        ) {}
                    }
                }
            }
        }

        val inputShapeBitmap = captureNodeBitmap(rootView, "polished_panel_input_shape")
        val defaultPanelBitmap = captureNodeBitmap(rootView, "polished_panel_default_shape")

        // At (5, 5), distance to 10dp arc center (10, 10) is ~7.07 < 10 (inside),
        // while distance to 22dp arc center (22, 22) is ~24.04 > 22 (outside).
        assertColorsDiffer(
            "POLISHED PANEL with explicit 10dp inputShape must fill (5, 5) inside its 10dp corner",
            outerBackdrop,
            inputShapeBitmap.pixelColor(5, 5),
        )
        assertColorClose(
            "POLISHED PANEL with default 22dp panelShape must leave (5, 5) outside its 22dp corner as backdrop",
            outerBackdrop,
            defaultPanelBitmap.pixelColor(5, 5),
        )
    }

    @Test
    fun polishedBottomDockChatBarConfigActivatesFrostedChromeAndFocusBorder() {
        val palette = Palettes.byKey("ink")
        val pack = LayoutPacks.POLISHED
        val look = LookResolver.resolve(
            pack,
            buildLinkpointColorScheme(palette, pack),
            buildLinkpointExtraColors(palette, pack),
        )

        val focusedGlass = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.BOTTOM_DOCK,
            look = look,
            inputFocused = true,
            glassEnabled = true,
        )
        assertEquals(CircleShape, focusedGlass.shape)
        assertEquals(Color.Transparent, focusedGlass.containerColor)
        assertNull(focusedGlass.border)
        assertFalse(focusedGlass.applySurfaceTreatment)
        assertEquals(look.liquidGlassForeground, focusedGlass.contentColor)
        assertEquals(look.inputFocusedBorder, focusedGlass.liquidGlassBorderColor)

        val focusedNoGlass = resolveWorldChatBarSurfaceConfig(
            navChrome = NavChrome.BOTTOM_DOCK,
            look = look,
            inputFocused = true,
            glassEnabled = false,
        )
        assertEquals(look.inputShape, focusedNoGlass.shape)
        assertEquals(1f, focusedNoGlass.containerColor.alpha, 0.001f)
        assertEquals(look.borderStroke(color = look.inputFocusedBorder), focusedNoGlass.border)
        assertTrue(focusedNoGlass.applySurfaceTreatment)
        assertNull(focusedNoGlass.contentColor)
        assertNull(focusedNoGlass.liquidGlassBorderColor)
    }

    @Test
    fun frostedThemedSurfaceAndCardForwardDrawRimAndSuppressDuplicateShaderRim() {
        val palette = Palettes.byKey("ink")
        val explicitBorderColor = Color(0x8000FF00)
        // Non-SolidColor brush border stays on Surface.border (surfaceBorder != null) so FROSTED must forward drawRim = false.
        val gradientBorder = BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(listOf(explicitBorderColor, explicitBorderColor)),
        )
        val frostedPacks = listOf(LayoutPacks.ORBITAL, LayoutPacks.LIQUID_GLASS)

        for (pack in frostedPacks) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            val (_, borderedPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                border = gradientBorder,
            )
            assertTrue("${pack.key}: bordered frosted surface must keep shader backdrop", borderedPolicy.useShaderBackdrop)
            assertEquals("${pack.key}: gradient-bordered frosted surface must keep caller border", gradientBorder, borderedPolicy.surfaceBorder)

            val (_, unborderedPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                useDefaultBorder = false,
            )
            assertTrue("${pack.key}: unbordered frosted surface must keep shader backdrop", unborderedPolicy.useShaderBackdrop)
            assertNull("${pack.key}: unbordered frosted surface must have null surfaceBorder", unborderedPolicy.surfaceBorder)
        }

        val pack = LayoutPacks.ORBITAL
        val extra = buildLinkpointExtraColors(palette, pack)
        val outerBackdrop = Color(0xFFFF00FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = palette, layout = pack) {
                    val cs = MaterialTheme.colorScheme
                    val rimColor = Color(0xFFFF0000)
                    Row(modifier = Modifier.background(outerBackdrop)) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.FROSTED,
                                    resolvedContainer = cs.surfaceContainer,
                                    isLight = extra.isLight,
                                    colorScheme = cs,
                                    cornerRadius = pack.cornerMedium,
                                    bevelThickness = 0.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = true,
                                    frostedRimBorderColor = rimColor,
                                    frostedRimBorderWidth = 1.dp,
                                    drawRim = false,
                                )
                                .testTag("frosted_treatment_no_rim"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.FROSTED,
                                    resolvedContainer = cs.surfaceContainer,
                                    isLight = extra.isLight,
                                    colorScheme = cs,
                                    cornerRadius = pack.cornerMedium,
                                    bevelThickness = 0.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = true,
                                    frostedRimBorderColor = rimColor,
                                    frostedRimBorderWidth = 1.dp,
                                    drawRim = true,
                                )
                                .testTag("frosted_treatment_with_rim"),
                        )
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = cs.surfaceContainer,
                            border = gradientBorder,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("frosted_surface_bordered"),
                        ) {}
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("frosted_surface_unbordered"),
                        ) {}
                        ThemedCard(
                            containerColor = cs.surfaceContainer,
                            border = gradientBorder,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("frosted_card_bordered"),
                        ) {}
                    }
                }
            }
        }

        val noRimBitmap = captureNodeBitmap(rootView, "frosted_treatment_no_rim")
        val withRimBitmap = captureNodeBitmap(rootView, "frosted_treatment_with_rim")
        val borderedSurfaceBitmap = captureNodeBitmap(rootView, "frosted_surface_bordered")
        val unborderedSurfaceBitmap = captureNodeBitmap(rootView, "frosted_surface_unbordered")
        val borderedCardBitmap = captureNodeBitmap(rootView, "frosted_card_bordered")

        assertColorsDiffer(
            "FROSTED themedSurfaceTreatment drawRim=true must paint rim at top edge y=0 compared to drawRim=false",
            noRimBitmap.pixelColor(32, 0),
            withRimBitmap.pixelColor(32, 0),
        )
        assertColorClose(
            "FROSTED drawRim=false and drawRim=true must share identical interior fill at y=10",
            noRimBitmap.pixelColor(32, 10),
            withRimBitmap.pixelColor(32, 10),
        )

        val expectedBorderedEdge = explicitBorderColor.compositeOver(noRimBitmap.pixelColor(32, 0))
        assertColorClose(
            "Bordered frosted ThemedSurface top edge y=0 must composite only the explicit border without a duplicate shader rim",
            expectedBorderedEdge,
            borderedSurfaceBitmap.pixelColor(32, 0),
        )
        assertColorClose(
            "Bordered frosted ThemedCard top edge y=0 must composite only the explicit border without a duplicate shader rim",
            expectedBorderedEdge,
            borderedCardBitmap.pixelColor(32, 0),
        )
        assertColorsDiffer(
            "Unbordered frosted ThemedSurface top edge y=0 must retain its single frosted shader rim",
            noRimBitmap.pixelColor(32, 0),
            unborderedSurfaceBitmap.pixelColor(32, 0),
        )
    }

    @Test
    fun frostedThemedSurfacePropagatesAsymmetricCornerRadiiToLiquidGlassShader() {
        val topRoundedSheetShape = RoundedCornerShape(
            topStart = 20.dp,
            topEnd = 20.dp,
            bottomEnd = 0.dp,
            bottomStart = 0.dp,
        )
        val trailingSideSheetShape = RoundedCornerShape(
            topStart = 18.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 18.dp,
        )
        val outerBackdrop = Color(0xFFFF00FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.ORBITAL) {
                    val cs = MaterialTheme.colorScheme
                    Row(modifier = Modifier.background(outerBackdrop)) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = topRoundedSheetShape,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("frosted_top_rounded_sheet"),
                        ) {}
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = trailingSideSheetShape,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("frosted_trailing_side_sheet"),
                        ) {}
                        ThemedCard(
                            shape = topRoundedSheetShape,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("frosted_top_rounded_card"),
                        ) {}
                    }
                }
            }
        }

        val topRoundedBitmap = captureNodeBitmap(rootView, "frosted_top_rounded_sheet")
        assertColorClose(
            "Top-rounded frosted sheet must leave top-left outside rounded arc as backdrop",
            outerBackdrop,
            topRoundedBitmap.pixelColor(0, 0),
        )
        assertColorClose(
            "Top-rounded frosted sheet must leave top-right outside rounded arc as backdrop",
            outerBackdrop,
            topRoundedBitmap.pixelColor(63, 0),
        )
        assertColorsDiffer(
            "Top-rounded frosted sheet must fill square bottom-left corner without rounding it off",
            outerBackdrop,
            topRoundedBitmap.pixelColor(0, 63),
        )
        assertColorsDiffer(
            "Top-rounded frosted sheet must fill square bottom-right corner without rounding it off",
            outerBackdrop,
            topRoundedBitmap.pixelColor(63, 63),
        )

        val sideSheetBitmap = captureNodeBitmap(rootView, "frosted_trailing_side_sheet")
        assertColorClose(
            "Trailing frosted side sheet must leave top-left outside rounded arc as backdrop",
            outerBackdrop,
            sideSheetBitmap.pixelColor(0, 0),
        )
        assertColorClose(
            "Trailing frosted side sheet must leave bottom-left outside rounded arc as backdrop",
            outerBackdrop,
            sideSheetBitmap.pixelColor(0, 63),
        )
        assertColorsDiffer(
            "Trailing frosted side sheet must fill square top-right corner",
            outerBackdrop,
            sideSheetBitmap.pixelColor(63, 0),
        )
        assertColorsDiffer(
            "Trailing frosted side sheet must fill square bottom-right corner",
            outerBackdrop,
            sideSheetBitmap.pixelColor(63, 63),
        )

        val topRoundedCardBitmap = captureNodeBitmap(rootView, "frosted_top_rounded_card")
        assertColorClose(
            "Top-rounded frosted ThemedCard must leave top-left outside rounded arc as backdrop",
            outerBackdrop,
            topRoundedCardBitmap.pixelColor(0, 0),
        )
        assertColorsDiffer(
            "Top-rounded frosted ThemedCard must fill square bottom-left corner without rounding it off",
            outerBackdrop,
            topRoundedCardBitmap.pixelColor(0, 63),
        )
    }

    @Test
    fun circularBadgeThemedSurfaceResolvesCircularShaderRadiusOnOrbitalHud() {
        assertEquals(0.dp, resolveThemedSurfaceUniformCornerRadius(RectangleShape))
        assertEquals(14.dp, resolveThemedSurfaceUniformCornerRadius(RoundedCornerShape(14.dp)))
        assertEquals(999.dp, resolveThemedSurfaceUniformCornerRadius(CircleShape))
        assertNull(
            "Asymmetric RoundedCornerShape must return null uniform radius",
            resolveThemedSurfaceUniformCornerRadius(
                RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            ),
        )
        assertEquals(8.dp, resolveThemedSurfaceUniformCornerRadius(CutCornerShape(8.dp)))
        assertNull(
            "Non-CornerBasedShape must return null uniform radius",
            resolveThemedSurfaceUniformCornerRadius(GenericShape { _, _ -> }),
        )

        val palette = Palettes.byKey("ink")
        val pack = LayoutPacks.ORBITAL
        val scheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val look = LookResolver.resolve(pack, scheme, extra)
        val (_, badgePolicy) = resolveThemedSurfacePolicy(
            look = look,
            colorScheme = scheme,
            glassEnabled = true,
            role = ThemedSurfaceRole.BADGE,
            shape = CircleShape,
            containerColor = scheme.surfaceContainer,
            useDefaultBorder = false,
        )
        val outerBackdrop = Color(0xFFFF00FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = palette, layout = pack) {
                    val cs = MaterialTheme.colorScheme
                    Row(modifier = Modifier.background(outerBackdrop)) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = CircleShape,
                            containerColor = cs.surfaceContainer,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("orbital_circle_badge"),
                        ) {}
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.FROSTED,
                                    resolvedContainer = cs.surfaceContainer,
                                    isLight = extra.isLight,
                                    colorScheme = cs,
                                    cornerRadius = 18.dp,
                                    bevelThickness = 0.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = true,
                                    frostedRimBorderColor = badgePolicy.frostedRimBorderColor,
                                    frostedRimBorderWidth = badgePolicy.frostedRimBorderWidth,
                                    overlayColor = look.paletteOverlayColor,
                                    overlayOpacity = look.paletteOverlayOpacity,
                                    overlayBlendMode = look.paletteOverlayBlendMode,
                                    drawRim = true,
                                )
                                .testTag("orbital_circle_ref_18dp"),
                        )
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .themedSurfaceTreatment(
                                    surfaceTreatment = SurfaceTreatment.FROSTED,
                                    resolvedContainer = cs.surfaceContainer,
                                    isLight = extra.isLight,
                                    colorScheme = cs,
                                    cornerRadius = pack.cornerSmall,
                                    bevelThickness = 0.dp,
                                    glassEnabled = true,
                                    useShaderBackdrop = true,
                                    frostedRimBorderColor = badgePolicy.frostedRimBorderColor,
                                    frostedRimBorderWidth = badgePolicy.frostedRimBorderWidth,
                                    overlayColor = look.paletteOverlayColor,
                                    overlayOpacity = look.paletteOverlayOpacity,
                                    overlayBlendMode = look.paletteOverlayBlendMode,
                                    drawRim = true,
                                )
                                .testTag("orbital_circle_wrong_14dp"),
                        )
                    }
                }
            }
        }

        val badgeBitmap = captureNodeBitmap(rootView, "orbital_circle_badge")
        val ref18dpBitmap = captureNodeBitmap(rootView, "orbital_circle_ref_18dp")
        val wrong14dpBitmap = captureNodeBitmap(rootView, "orbital_circle_wrong_14dp")

        assertColorClose(
            "36dp CircleShape BADGE must match 18dp circular shader arc on top-left diagonal",
            ref18dpBitmap.pixelColor(5, 5),
            badgeBitmap.pixelColor(5, 5),
        )
        assertColorsDiffer(
            "36dp CircleShape BADGE must not fall back to clipped 14dp BADGE corner radius",
            wrong14dpBitmap.pixelColor(5, 5),
            badgeBitmap.pixelColor(5, 5),
        )
    }

    @Test
    fun moreProfileCardAlignsLiquidGlassCornerRadiusWithCardShapeOnOrbitalHud() {
        val palette = Palettes.byKey("ink")
        val pack = LayoutPacks.ORBITAL
        val scheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val look = LookResolver.resolve(pack, scheme, extra)
        assertEquals(
            "ORBITAL_HUD look.cardShape must match layout.cornerMedium (20.dp)",
            pack.cornerMedium,
            resolveThemedSurfaceUniformCornerRadius(look.cardShape),
        )

        val outerBackdrop = Color(0xFFFF00FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = palette, layout = pack) {
                    val activeLook = LocalLinkpointLook.current
                    val hubChrome = resolveMoreHubChromeConfig(
                        layout = pack,
                        look = activeLook,
                        glassEnabled = true,
                    )
                    Column(modifier = Modifier.background(outerBackdrop)) {
                        Box(
                            modifier = Modifier
                                .width(220.dp)
                                .testTag("more_profile_card_orbital"),
                        ) {
                            MoreProfileCard(
                                accountLabel = "Resident Test",
                                presenceStatus = PresenceStatus.ONLINE,
                                layout = pack,
                                look = activeLook,
                                hubChrome = hubChrome,
                                glassEnabled = true,
                                onClick = {},
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(220.dp, 80.dp)
                                .clip(activeLook.cardShape)
                                .themedLiquidGlass(
                                    cornerRadius = pack.cornerMedium,
                                    alpha = 0.80f,
                                    refractionStrength = 0.9f,
                                )
                                .testTag("more_profile_ref_20dp"),
                        )
                        Box(
                            modifier = Modifier
                                .size(220.dp, 80.dp)
                                .clip(activeLook.cardShape)
                                .themedLiquidGlass(
                                    cornerRadius = pack.cornerLarge,
                                    alpha = 0.80f,
                                    refractionStrength = 0.9f,
                                )
                                .testTag("more_profile_wrong_26dp"),
                        )
                    }
                }
            }
        }

        val profileBitmap = captureNodeBitmap(rootView, "more_profile_card_orbital")
        val ref20dpBitmap = captureNodeBitmap(rootView, "more_profile_ref_20dp")
        val wrong26dpBitmap = captureNodeBitmap(rootView, "more_profile_wrong_26dp")

        assertColorClose(
            "MoreProfileCard top-left 20dp corner arc must align with look.cardShape (layout.cornerMedium)",
            ref20dpBitmap.pixelColor(6, 6),
            profileBitmap.pixelColor(6, 6),
        )
        assertColorsDiffer(
            "MoreProfileCard must not leave an unshaded gap from a 26dp cornerLarge shader radius",
            wrong26dpBitmap.pixelColor(6, 6),
            profileBitmap.pixelColor(6, 6),
        )
    }

    @Test
    fun themedDropdownMenuAlignsFrostedCornerRadiusWithPanelShapeOnOrbitalHud() {
        val palette = Palettes.byKey("ink")
        val orbitalScheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
        val orbitalExtra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
        val orbitalLook = LookResolver.resolve(LayoutPacks.ORBITAL, orbitalScheme, orbitalExtra)
        assertEquals(
            "ORBITAL_HUD dropdown shader radius must match panelShape (26.dp)",
            LayoutPacks.ORBITAL.cornerLarge,
            resolveThemedDropdownCornerRadius(orbitalLook.panelShape, LayoutPacks.ORBITAL),
        )

        val liquidScheme = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
        val liquidExtra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS)
        val liquidLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, liquidScheme, liquidExtra)
        assertEquals(
            "LIQUID_GLASS dropdown shader radius must match panelShape (22.dp)",
            LayoutPacks.LIQUID_GLASS.cornerLarge,
            resolveThemedDropdownCornerRadius(liquidLook.panelShape, LayoutPacks.LIQUID_GLASS),
        )
        assertEquals(
            "Custom symmetric dropdown shape must take precedence over layout.cornerLarge",
            10.dp,
            resolveThemedDropdownCornerRadius(RoundedCornerShape(10.dp), LayoutPacks.ORBITAL),
        )
        assertEquals(
            "Custom symmetric CutCornerShape dropdown must extract its chamfer size",
            8.dp,
            resolveThemedDropdownCornerRadius(CutCornerShape(8.dp), LayoutPacks.ORBITAL),
        )
        assertEquals(
            "Unsupported dropdown shape must fall back to layout.cornerLarge",
            LayoutPacks.ORBITAL.cornerLarge,
            resolveThemedDropdownCornerRadius(GenericShape { _, _ -> }, LayoutPacks.ORBITAL),
        )

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.ORBITAL) {
                Box(modifier = Modifier.size(200.dp)) {
                    ThemedDropdownMenu(
                        expanded = true,
                        onDismissRequest = {},
                        modifier = Modifier.testTag("orbital_dropdown_menu"),
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Teleport") },
                            onClick = {},
                            modifier = Modifier.testTag("orbital_dropdown_item"),
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("orbital_dropdown_menu").assertIsDisplayed()
        composeRule.onNodeWithTag("orbital_dropdown_item").assertIsDisplayed()
    }

    @Test
    fun nestedThemedSurfaceInsideFrostedHostSkipsSecondShaderAcrossAllFourFrostedPacks() {
        val frostedPacks = listOf(
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )
        val palette = Palettes.ALL.first()
        for (pack in frostedPacks) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            assertEquals(SurfaceTreatment.FROSTED, look.surfaceTreatment)

            // Outer surface outside any frosted host activates shader backdrop.
            val (_, outerPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                role = ThemedSurfaceRole.CARD,
                inFrostedHost = false,
            )
            assertTrue("${pack.key} outer ThemedSurface must activate shader backdrop", outerPolicy.useShaderBackdrop)
            assertEquals(Color.Transparent, outerPolicy.surfaceColor)

            // Nested surface inside an active frosted host must skip the second shader pass
            // and render a lightweight tonal inset with a single subtle hairline border.
            val (_, nestedPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                role = ThemedSurfaceRole.TILE,
                inFrostedHost = true,
            )
            assertFalse("${pack.key} nested ThemedSurface must skip second shader backdrop", nestedPolicy.useShaderBackdrop)
            assertTrue("${pack.key} nested tonal inset must remain translucent", nestedPolicy.surfaceColor.alpha in 0.01f..0.25f)
            assertNotNull("${pack.key} nested tonal inset must retain a subtle hairline border", nestedPolicy.surfaceBorder)
            assertEquals(0.dp, nestedPolicy.tonalElevation)
            assertEquals(0.dp, nestedPolicy.shadowElevation)

            // Explicit semantic accent container (e.g. selected segmented chip) keeps its fill without a second shader.
            val (_, activeAccentPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                role = ThemedSurfaceRole.TILE,
                containerColor = look.segActiveContainer,
                useDefaultBorder = false,
                inFrostedHost = true,
            )
            assertFalse("${pack.key} active chip inside frosted host must skip shader backdrop", activeAccentPolicy.useShaderBackdrop)
            assertEquals(look.segActiveContainer, activeAccentPolicy.surfaceColor)

            // Nested ThemedCard also suppresses second shader pass inside a frosted host.
            val nestedCardPolicy = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                inFrostedHost = true,
            )
            assertFalse("${pack.key} nested ThemedCard must skip second shader backdrop", nestedCardPolicy.useShaderBackdrop)

            // When glass is disabled, frosted fallback remains opaque regardless of inFrostedHost.
            val (_, disabledPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
                role = ThemedSurfaceRole.CARD,
                inFrostedHost = true,
            )
            assertFalse(disabledPolicy.useShaderBackdrop)
            assertEquals(1f, disabledPolicy.surfaceColor.alpha, 0.001f)
        }

        // Non-frosted packs (GLOSS, BEVEL, AQUA_PORCELAIN, STANDARD) are unaffected by inFrostedHost.
        for (nonFrostedPack in listOf(LayoutPacks.FRUTIGER_AERO, LayoutPacks.WIN95, LayoutPacks.MAC_AQUA, LayoutPacks.SWISS)) {
            val scheme = buildLinkpointColorScheme(palette, nonFrostedPack)
            val extra = buildLinkpointExtraColors(palette, nonFrostedPack)
            val look = LookResolver.resolve(nonFrostedPack, scheme, extra)
            val (_, baseline) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                inFrostedHost = false,
            )
            val (_, withFlag) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
                inFrostedHost = true,
            )
            assertEquals("${nonFrostedPack.key} policy must be unchanged", baseline, withFlag)
        }
    }

    @Test
    fun themedDockedSheetAndFrostedSurfacePropagateFrostedHostScopeAcrossAllFourFrostedPacks() {
        val frostedPacks = listOf(
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )
        val palette = Palettes.ALL.first()
        val observedSheetHost = mutableMapOf<String, Boolean>()
        val observedSheetInk = mutableMapOf<String, Color>()
        val observedSurfaceHost = mutableMapOf<String, Boolean>()
        val observedSurfaceInk = mutableMapOf<String, Color>()
        val expectedInk = mutableMapOf<String, Color>()

        composeRule.setContent {
            Column {
                for (pack in frostedPacks) {
                    LinkpointTheme(palette = palette, layout = pack) {
                        val look = LocalLinkpointLook.current
                        expectedInk[pack.key] = look.liquidGlassForeground
                        CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                            ThemedDockedSheetSurface(paneTitleText = "Sheet ${pack.key}") {
                                observedSheetHost[pack.key] = LocalFrostedBackdropHost.current
                                observedSheetInk[pack.key] = LocalContentColor.current
                                ThemedSurface(role = ThemedSurfaceRole.TILE) {
                                    Text("Nested in sheet ${pack.key}")
                                }
                            }
                            ThemedSurface(role = ThemedSurfaceRole.CARD) {
                                observedSurfaceHost[pack.key] = LocalFrostedBackdropHost.current
                                observedSurfaceInk[pack.key] = LocalContentColor.current
                                ThemedSurface(role = ThemedSurfaceRole.TILE) {
                                    Text("Nested in surface ${pack.key}")
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (pack in frostedPacks) {
            assertTrue("${pack.key} ThemedDockedSheetSurface must set LocalFrostedBackdropHost=true", observedSheetHost[pack.key] == true)
            assertEquals("${pack.key} ThemedDockedSheetSurface must provide liquidGlassForeground", expectedInk[pack.key], observedSheetInk[pack.key])
            assertTrue("${pack.key} frosted ThemedSurface must set LocalFrostedBackdropHost=true", observedSurfaceHost[pack.key] == true)
            assertEquals("${pack.key} frosted ThemedSurface must provide liquidGlassForeground", expectedInk[pack.key], observedSurfaceInk[pack.key])
        }
    }

    @Test
    fun m3ExpressiveParcelAudioBarSnackbarAndShellBodyHonorTonalAndShadowContracts() {
        val palette = Palettes.byKey("material_design")
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE)
        val look = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, scheme, extra)

        assertEquals(
            "M3_EXPRESSIVE ParcelAudioBar tonal elevation must resolve to 0.dp",
            0.dp,
            resolveShellChromeElevation(
                shadowPolicy = look.shadowPolicy,
                cardElevation = look.cardTonalElevation,
                surfaceTreatment = look.surfaceTreatment,
                glassEnabled = true,
            ),
        )
        assertEquals(
            "M3_EXPRESSIVE ParcelAudioBar shadow elevation must preserve 4.dp",
            4.dp,
            resolveShellChromeElevation(
                shadowPolicy = look.shadowPolicy,
                cardElevation = look.cardElevation,
                surfaceTreatment = look.surfaceTreatment,
                glassEnabled = true,
            ),
        )

        val snackbarStyle = resolveLinkpointSnackbarStyle(look, scheme)
        assertEquals("M3_EXPRESSIVE snackbar tonalElevation must be 0.dp", 0.dp, snackbarStyle.tonalElevation)
        assertTrue("M3_EXPRESSIVE snackbar shadow elevation must be >= 6.dp", snackbarStyle.elevation >= 6.dp)

        var rootView: View? = null
        var expectedBarBg = Color.Unspecified
        var expectedSnackbarBg = Color.Unspecified
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = LayoutPacks.M3_EXPRESSIVE) {
                expectedBarBg = MaterialTheme.colorScheme.surfaceContainerLow
                expectedSnackbarBg = MaterialTheme.colorScheme.inverseSurface
                val snackState = remember { SnackbarHostState() }
                LaunchedEffect(Unit) {
                    snackState.showSnackbar("Parcel updated")
                }
                val shellState = ShellChromeState(
                    title = "Chat",
                    subtitle = "Material 3 Expressive",
                    balance = "L$ 0",
                    isWide = false,
                    snack = snackState,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.CHAT,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                )
                Column {
                    ParcelAudioBarContent(
                        audioState = ParcelAudioState(),
                        audioSettings = AudioSettings(),
                        compact = true,
                        onPrimaryAction = {},
                        onToggleMusicMute = {},
                        onVolumeChange = {},
                    )
                    Box(modifier = Modifier.size(360.dp, 420.dp)) {
                        M3ExpressiveShell(state = shellState) {
                            Text("Body Content")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. ParcelAudioBar keeps exact surfaceContainerLow (0.dp tonal) while preserving non-zero shadowElevation
        val audioBarNode = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed().fetchSemanticsNode()
        val audioBarShadows = extractModifierShadowElevations(audioBarNode.layoutInfo.getModifierInfo().map { it.modifier })
        assertTrue(
            "M3_EXPRESSIVE ParcelAudioBar must preserve non-zero shadowElevation, got $audioBarShadows",
            audioBarShadows.any { it > 0f },
        )
        val audioBarBitmap = captureNodeBitmap(checkNotNull(rootView), "parcel_audio_bar")
        assertColorClose(
            "M3_EXPRESSIVE ParcelAudioBar must render exact surfaceContainerLow without tonal tint",
            expected = expectedBarBg,
            actual = audioBarBitmap.pixelColor(2, 2),
        )

        // 2. LinkpointSnackbarHost keeps exact inverseSurface (0.dp tonal) while preserving non-zero shadowElevation
        val snackbarNode = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed().fetchSemanticsNode()
        val snackbarShadows = extractModifierShadowElevations(snackbarNode.layoutInfo.getModifierInfo().map { it.modifier })
        assertTrue(
            "M3_EXPRESSIVE LinkpointSnackbarHost must preserve non-zero shadowElevation, got $snackbarShadows",
            snackbarShadows.any { it > 0f },
        )
        val snackbarBitmap = captureNodeBitmap(checkNotNull(rootView), "linkpoint_snackbar_surface")
        assertColorClose(
            "M3_EXPRESSIVE LinkpointSnackbarHost must render exact inverseSurface without tonal tint",
            expected = expectedSnackbarBg,
            actual = snackbarBitmap.pixelColor(snackbarBitmap.width / 2, 2),
        )

        // 3. M3ExpressiveShell body sheet zeroes shadowElevation so it does not inherit the 4.dp CARD drop shadow
        val bodySheetNode = composeRule.onNodeWithTag("shell_m3_expressive_body_sheet").assertIsDisplayed().fetchSemanticsNode()
        val bodySheetShadows = extractModifierShadowElevations(bodySheetNode.layoutInfo.getModifierInfo().map { it.modifier })
        assertTrue(
            "M3ExpressiveShell body sheet must resolve 0.dp shadowElevation, got $bodySheetShadows",
            bodySheetShadows.all { it == 0f },
        )
        // 4. Standard (non-high-contrast) portrait M3ExpressiveShell omits the top divider on NavigationBar
        val _ = composeRule.onNodeWithTag("shell_m3_expressive_dock").assertIsDisplayed()
        composeRule.onNodeWithTag(M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG).assertDoesNotExist()
    }

    @Test
    fun m3ExpressivePortraitNavigationBarRendersTopDividerInHighContrast() {
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrastOverride = true,
            ) {
                val snackState = remember { SnackbarHostState() }
                val shellState = ShellChromeState(
                    title = "Chat",
                    subtitle = "Material 3 Expressive",
                    balance = "L$ 0",
                    isWide = false,
                    snack = snackState,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.CHAT,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                )
                Box(modifier = Modifier.size(360.dp, 640.dp)) {
                    M3ExpressiveShell(state = shellState) {
                        Text("Body Content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_m3_expressive_dock").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG).assertIsDisplayed()
    }

    @Test
    fun themedClickableSurfaceExtractsShapeCornerRadiiAndPreservesCalibratedThemeOnOptOut() {
        val orbitalPack = LayoutPacks.ORBITAL
        val palette = Palettes.byKey("noir")
        val scheme = buildLinkpointColorScheme(palette, orbitalPack)
        val extra = buildLinkpointExtraColors(palette, orbitalPack)
        val orbitalLook = LookResolver.resolve(orbitalPack, scheme, extra, palette.effects)

        // Pure corner-geometry parity checks matching ThemedSurface
        val circleGeometry = resolveThemedSurfaceCornerGeometry(
            shape = CircleShape,
            role = ThemedSurfaceRole.CARD,
            layout = orbitalPack,
        )
        assertEquals(999.dp, circleGeometry.effectiveCornerRadius)
        assertEquals(999.dp, circleGeometry.effectiveBottomCornerRadius)
        assertNull(circleGeometry.asymmetricCornerRadii)

        val orbitalButtonGeometry = resolveThemedSurfaceCornerGeometry(
            shape = orbitalLook.buttonShape,
            role = ThemedSurfaceRole.CARD,
            layout = orbitalPack,
        )
        assertEquals(999.dp, orbitalButtonGeometry.effectiveCornerRadius)
        assertEquals(999.dp, orbitalButtonGeometry.effectiveBottomCornerRadius)
        assertNull(orbitalButtonGeometry.asymmetricCornerRadii)

        val rectGeometry = resolveThemedSurfaceCornerGeometry(
            shape = RectangleShape,
            role = ThemedSurfaceRole.CARD,
            layout = orbitalPack,
        )
        assertEquals(0.dp, rectGeometry.effectiveCornerRadius)
        assertEquals(0.dp, rectGeometry.effectiveBottomCornerRadius)
        assertNull(rectGeometry.asymmetricCornerRadii)

        val expectedFrostedSpec = resolveFrostedSurfaceTreatment(
            resolvedContainer = scheme.hudOverlaySurface(orbitalLook),
            isLight = extra.isLight,
            colorScheme = scheme,
            rawContentColor = scheme.onSurface,
            overlayColor = if (orbitalLook.paletteOverlayEnabled) orbitalLook.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (orbitalLook.paletteOverlayEnabled) orbitalLook.paletteOverlayOpacity else 0f,
            overlayBlendMode = orbitalLook.paletteOverlayBlendMode,
        )

        var treatedMaterialPrimary = Color.Unspecified
        var treatedLocalPrimary = Color.Unspecified
        var treatedMaterialOnSurfaceVariant = Color.Unspecified
        var optOutMaterialPrimary = Color.Unspecified
        var optOutLocalPrimary = Color.Unspecified
        var optOutMaterialOnSurfaceVariant = Color.Unspecified
        val outerBackdrop = Color(0xFFFF00FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(
                LocalDensity provides Density(1f),
                LocalGlassEffectsEnabled provides true,
            ) {
                LinkpointTheme(palette = palette, layout = orbitalPack) {
                    val cs = MaterialTheme.colorScheme
                    val look = LocalLinkpointLook.current
                    Row(modifier = Modifier.background(outerBackdrop)) {
                        ThemedClickableSurface(
                            onClick = {},
                            role = ThemedSurfaceRole.CARD,
                            shape = look.buttonShape,
                            color = cs.hudOverlaySurface(look),
                            contentColor = cs.onSurface,
                            useDefaultBorder = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("clickable_orbital_pill_treated"),
                        ) {
                            treatedMaterialPrimary = MaterialTheme.colorScheme.primary
                            treatedLocalPrimary = LocalLinkpointColorScheme.current.primary
                            treatedMaterialOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        ThemedClickableSurface(
                            onClick = {},
                            role = ThemedSurfaceRole.CARD,
                            shape = look.buttonShape,
                            color = cs.hudOverlaySurface(look),
                            contentColor = cs.onSurface,
                            useDefaultBorder = false,
                            applySurfaceTreatment = false,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("clickable_orbital_pill_opt_out"),
                        ) {
                            optOutMaterialPrimary = MaterialTheme.colorScheme.primary
                            optOutLocalPrimary = LocalLinkpointColorScheme.current.primary
                            optOutMaterialOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("clickable_orbital_pill_treated").assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("clickable_orbital_pill_opt_out").assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

        // Both treated and opt-out clickable surfaces provide calibrated frosted tokens
        assertEquals(expectedFrostedSpec.primary, treatedMaterialPrimary)
        assertEquals(expectedFrostedSpec.primary, treatedLocalPrimary)
        assertEquals(expectedFrostedSpec.onSurfaceVariant, treatedMaterialOnSurfaceVariant)
        assertEquals(expectedFrostedSpec.primary, optOutMaterialPrimary)
        assertEquals(expectedFrostedSpec.primary, optOutLocalPrimary)
        assertEquals(expectedFrostedSpec.onSurfaceVariant, optOutMaterialOnSurfaceVariant)

        // At (6, 6) inside a 64x64 circular/pill button, radius=32dp (from 999dp) leaves (6, 6)
        // outside the circle (distance to (32, 32) = 36.77 > 32), whereas hardcoded 20dp would draw inside.
        val treatedBitmap = captureNodeBitmap(rootView, "clickable_orbital_pill_treated")
        assertColorClose(
            "Orbital pill ThemedClickableSurface must clip frosted shader to 999dp circular contour at (6, 6)",
            expected = outerBackdrop,
            actual = treatedBitmap.pixelColor(6, 6),
        )
    }

    @Test
    fun nestedInteractiveFrostedControlsSkipSecondShaderAndSegmentedBarNeverDoubleStacks() {
        val entries = listOf(
            SubViewEntry(id = "first", label = "First"),
            SubViewEntry(id = "second", label = "Second"),
        )
        val palette = Palettes.byKey("noir")

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Column(modifier = Modifier.width(360.dp)) {
                        Box(modifier = Modifier.testTag("standalone_segmented_bar_wrapper")) {
                            ThemedSegmentedSubViewBar(
                                entries = entries,
                                selectedId = "first",
                                onSelect = {},
                                rowTestTag = "standalone_segmented_row",
                                testTagProvider = { "standalone_seg_${it.id}" },
                            )
                        }
                        Box(modifier = Modifier.testTag("standalone_tab_row_wrapper")) {
                            ThemedTabRow(selectedTabIndex = 0) {
                                ThemedTab(selected = true, onClick = {}, label = "One")
                                ThemedTab(selected = false, onClick = {}, label = "Two")
                            }
                        }
                        ThemedDockedSheetSurface(paneTitleText = "Nested Sheet") {
                            Column {
                                ThemedClickableSurface(
                                    onClick = {},
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("nested_in_sheet_clickable"),
                                ) {
                                    Text("Sheet Clickable")
                                }
                                ThemedSurface(
                                    onClick = {},
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("nested_in_sheet_clickable_surface"),
                                ) {
                                    Text("Sheet Clickable Surface")
                                }
                                Box(modifier = Modifier.testTag("nested_in_sheet_tab_row_wrapper")) {
                                    ThemedTabRow(selectedTabIndex = 0) {
                                        ThemedTab(selected = true, onClick = {}, label = "Tab A")
                                        ThemedTab(selected = false, onClick = {}, label = "Tab B")
                                    }
                                }
                                Box(modifier = Modifier.testTag("nested_in_sheet_segmented_wrapper")) {
                                    ThemedSegmentedSubViewBar(
                                        entries = entries,
                                        selectedId = "first",
                                        onSelect = {},
                                        rowTestTag = "nested_segmented_row",
                                        testTagProvider = { "nested_seg_${it.id}" },
                                    )
                                }
                            }
                        }
                        ThemedCard {
                            ThemedClickableSurface(
                                onClick = {},
                                playInteractionSound = false,
                                modifier = Modifier.testTag("nested_in_card_clickable"),
                            ) {
                                Text("Card Clickable")
                            }
                        }
                        ThemedSurface(role = ThemedSurfaceRole.CARD) {
                            ThemedClickableSurface(
                                onClick = {},
                                playInteractionSound = false,
                                modifier = Modifier.testTag("nested_in_surface_clickable"),
                            ) {
                                Text("Surface Clickable")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "Standalone ThemedSegmentedSubViewBar must apply exactly 1 frosted shader pass (never 2 on selected pill)",
            1,
            countFrostedShaderModifiersInSubtree(
                composeRule.onNodeWithTag("standalone_segmented_bar_wrapper").fetchSemanticsNode(),
            ),
        )
        assertEquals(
            "Standalone ThemedTabRow must apply exactly 1 frosted shader pass",
            1,
            countFrostedShaderModifiersInSubtree(
                composeRule.onNodeWithTag("standalone_tab_row_wrapper").fetchSemanticsNode(),
            ),
        )
        assertEquals(
            "Nested ThemedClickableSurface inside ThemedDockedSheetSurface must apply 0 frosted shader passes",
            0,
            countFrostedShaderModifiersInSubtree(
                composeRule.onNodeWithTag("nested_in_sheet_clickable").fetchSemanticsNode(),
            ),
        )
        assertEquals(
            "Nested clickable ThemedSurface inside ThemedDockedSheetSurface must apply 0 frosted shader passes",
            0,
            countFrostedShaderModifiersInSubtree(
                composeRule.onNodeWithTag("nested_in_sheet_clickable_surface").fetchSemanticsNode(),
            ),
        )
        assertEquals(
            "Nested ThemedTabRow inside ThemedDockedSheetSurface must apply 0 frosted shader passes",
            0,
            countFrostedShaderModifiersInSubtree(
                composeRule.onNodeWithTag("nested_in_sheet_tab_row_wrapper").fetchSemanticsNode(),
            ),
        )
        assertEquals(
            "Nested ThemedSegmentedSubViewBar inside ThemedDockedSheetSurface must apply 0 frosted shader passes",
            0,
            countFrostedShaderModifiersInSubtree(
                composeRule.onNodeWithTag("nested_in_sheet_segmented_wrapper").fetchSemanticsNode(),
            ),
        )
        assertEquals(
            "Nested ThemedClickableSurface inside ThemedCard must apply 0 frosted shader passes",
            0,
            countFrostedShaderModifiersInSubtree(
                composeRule.onNodeWithTag("nested_in_card_clickable").fetchSemanticsNode(),
            ),
        )
        assertEquals(
            "Nested ThemedClickableSurface inside ThemedSurface must apply 0 frosted shader passes",
            0,
            countFrostedShaderModifiersInSubtree(
                composeRule.onNodeWithTag("nested_in_surface_clickable").fetchSemanticsNode(),
            ),
        )
    }

    @Test
    fun decoratedChromeShellContainersOmitCardBorderAndFallbackSheenWhenFrostedAndPreserveExplicitBordersWhenGlassDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.byKey("noir")
        val frostedPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )
        val explicitBorderColor = Color(0xFFFF00FF)
        val explicitBorder = BorderStroke(2.dp, explicitBorderColor)

        val currentPack = mutableStateOf(LayoutPacks.POLISHED)
        val glassEnabled = mutableStateOf(true)
        val callerBorder = mutableStateOf<BorderStroke?>(null)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = currentPack.value) {
                val cs = MaterialTheme.colorScheme
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled.value) {
                    Column(modifier = Modifier.width(320.dp)) {
                        Box(modifier = Modifier.testTag("chrome_top_bar_wrapper")) {
                            ShellTopBarFrame(
                                host = app.host,
                                applyStatusBarsPadding = false,
                                applySurfaceTreatment = true,
                                containerColor = cs.surfaceContainerHigh,
                                contentColor = cs.onSurface,
                                shape = RectangleShape,
                                border = callerBorder.value,
                                containerModifier = Modifier
                                    .height(48.dp)
                                    .testTag("chrome_top_bar_surface"),
                            ) {
                                Text("Top Bar")
                            }
                        }
                        Box(modifier = Modifier.testTag("chrome_bottom_bar_wrapper")) {
                            ShellBottomBarContainer(
                                minHeight = 56.dp,
                                color = cs.surfaceContainerHigh,
                                shape = RoundedCornerShape(16.dp),
                                border = callerBorder.value,
                                applySystemBarPadding = false,
                                applySurfaceTreatment = true,
                                containerModifier = Modifier.testTag("chrome_bottom_bar_surface"),
                            ) {
                                Text("Bottom Bar")
                            }
                        }
                        Box(
                            modifier = Modifier
                                .height(120.dp)
                                .testTag("chrome_rail_wrapper"),
                        ) {
                            DecoratedScrollableShellRail(
                                color = cs.surfaceContainerHigh,
                                shape = RectangleShape,
                                border = callerBorder.value,
                                applySystemBarPadding = false,
                                applySurfaceTreatment = true,
                                modifier = Modifier.testTag("chrome_rail_surface"),
                            ) {
                                Text("Rail")
                            }
                        }
                    }
                }
            }
        }

        val surfaceTags = listOf(
            "ShellTopBarFrame" to "chrome_top_bar_surface",
            "ShellBottomBarContainer" to "chrome_bottom_bar_surface",
            "DecoratedScrollableShellRail" to "chrome_rail_surface",
        )

        for (pack in frostedPacks) {
            // 1. glassEnabled = true, border = null: no look.cardBorder, no 1dp DrawBehind sheen, single frosted shader.
            currentPack.value = pack
            glassEnabled.value = true
            callerBorder.value = null
            composeRule.waitForIdle()

            for ((label, surfaceTag) in surfaceTags) {
                val surfaceNode = composeRule.onNodeWithTag(surfaceTag, useUnmergedTree = true).fetchSemanticsNode()
                val surfaceModifierNames = collectNodeModifierClassNames(surfaceNode.layoutInfo)
                val innerBoxModifierNames = collectDirectChildrenModifierClassNames(surfaceNode.layoutInfo)
                assertEquals(
                    "${pack.key} $label (glassEnabled=true, border=null) must not attach look.cardBorder via ThemedSurface (modifiers=$surfaceModifierNames)",
                    0,
                    surfaceModifierNames.count { it.contains("Border") },
                )
                assertEquals(
                    "${pack.key} $label (glassEnabled=true, border=null) must not attach 1dp DrawBehind sheen fallback from themedSurfaceTreatment (innerBoxModifiers=$innerBoxModifierNames)",
                    0,
                    innerBoxModifierNames.count { it == "DrawBehindElement" },
                )
                assertEquals(
                    "${pack.key} $label (glassEnabled=true, border=null) must apply exactly 1 frosted shader decoration",
                    1,
                    surfaceModifierNames.count { it == "ThemedLiquidGlassElement" || it == "LiquidGlassSurfaceElement" },
                )
            }

            // 2. glassEnabled = false, border = null: still omits look.cardBorder (no unintended 4-sided card border).
            glassEnabled.value = false
            callerBorder.value = null
            composeRule.waitForIdle()

            for ((label, surfaceTag) in surfaceTags) {
                val surfaceNode = composeRule.onNodeWithTag(surfaceTag, useUnmergedTree = true).fetchSemanticsNode()
                val surfaceModifierNames = collectNodeModifierClassNames(surfaceNode.layoutInfo)
                assertEquals(
                    "${pack.key} $label (glassEnabled=false, border=null) must not reintroduce look.cardBorder (modifiers=$surfaceModifierNames)",
                    0,
                    surfaceModifierNames.count { it.contains("Border") },
                )
            }

            // 3. glassEnabled = false, explicit caller border: restores and paints the explicit caller border.
            glassEnabled.value = false
            callerBorder.value = explicitBorder
            composeRule.waitForIdle()

            for ((label, surfaceTag) in surfaceTags) {
                val surfaceNode = composeRule.onNodeWithTag(surfaceTag, useUnmergedTree = true).fetchSemanticsNode()
                val surfaceModifierNames = collectNodeModifierClassNames(surfaceNode.layoutInfo)
                assertEquals(
                    "${pack.key} $label (glassEnabled=false, explicit border) must attach caller BorderStroke (modifiers=$surfaceModifierNames)",
                    1,
                    surfaceModifierNames.count { it.contains("Border") },
                )
                val bitmap = captureNodeBitmap(rootView, surfaceTag)
                assertColorClose(
                    "${pack.key} $label (glassEnabled=false, explicit border) must paint explicit border along top edge",
                    expected = explicitBorderColor,
                    actual = bitmap.pixelColor(bitmap.width / 2, 0),
                    tolerance = 0.08f,
                )
            }
        }
    }

    @Test
    fun metroMigratedFloatingOverlaysAttachViewportOverlayBorderInStandardAndHighContrast() {
        val palettes = listOf(
            Palettes.byKey("noir"),
            Palettes.ALL.first { it.light },
        )
        val currentPalette = mutableStateOf(palettes.first())
        val highContrast = mutableStateOf(false)

        val deltaGizmoFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                isPoserMode = false,
                mode = GizmoMode.TRANSLATE,
                coordFrame = GizmoCoordFrame.WORLD,
                pivotScreenX = 180f,
                pivotScreenY = 200f,
                deltaLabel = "+0.25m X",
            ),
        )
        val hintGizmoFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                isPoserMode = false,
                mode = GizmoMode.MEASURE,
                coordFrame = GizmoCoordFrame.WORLD,
                measureState = ProjectedMeasureState(
                    ruler = ProjectedMeasureRuler(
                        pointA = ProjectedMeasurePin(
                            pin = MeasurePinId.POINT_A,
                            worldPoint = Vec3(0f, 0f, 0f),
                            screenX = 140f,
                            screenY = 220f,
                            depth = 5f,
                        ),
                        pointB = null,
                        hasSegment = false,
                        totalMeters = 0f,
                        deltaX = 0f,
                        deltaY = 0f,
                        deltaZ = 0f,
                        midpointScreenX = 140f,
                        midpointScreenY = 220f,
                    ),
                ),
            ),
        )
        val measureGizmoFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                isPoserMode = false,
                mode = GizmoMode.MEASURE,
                coordFrame = GizmoCoordFrame.WORLD,
                measureState = ProjectedMeasureState(
                    ruler = ProjectedMeasureRuler(
                        pointA = ProjectedMeasurePin(
                            pin = MeasurePinId.POINT_A,
                            worldPoint = Vec3(0f, 0f, 0f),
                            screenX = 100f,
                            screenY = 300f,
                            depth = 5f,
                        ),
                        pointB = ProjectedMeasurePin(
                            pin = MeasurePinId.POINT_B,
                            worldPoint = Vec3(1.5f, 2.0f, 0f),
                            screenX = 260f,
                            screenY = 300f,
                            depth = 5f,
                        ),
                        hasSegment = true,
                        totalMeters = 2.5f,
                        deltaX = 1.5f,
                        deltaY = 2.0f,
                        deltaZ = 0f,
                        midpointScreenX = 180f,
                        midpointScreenY = 300f,
                    ),
                    clearanceSpans = listOf(
                        ProjectedClearanceSpan(
                            fromLocalId = 1L,
                            toLocalId = 2L,
                            axis = GizmoAxis.Z,
                            gapMeters = 1.85f,
                            startWorld = Vec3(0f, 0f, 0f),
                            endWorld = Vec3(0f, 0f, 1.85f),
                            startScreenX = 120f,
                            startScreenY = 240f,
                            endScreenX = 240f,
                            endScreenY = 240f,
                            midpointScreenX = 180f,
                            midpointScreenY = 240f,
                        ),
                    ),
                    avatarSilhouette = ProjectedAvatarSilhouette(
                        anchorWorld = Vec3(0f, 0f, 0f),
                        heightMeters = 2.0f,
                        shoulderWidthMeters = 0.48f,
                        footScreenX = 120f,
                        footScreenY = 340f,
                        headScreenX = 120f,
                        headScreenY = 190f,
                        shoulderLeftScreenX = 100f,
                        shoulderLeftScreenY = 220f,
                        shoulderRightScreenX = 140f,
                        shoulderRightScreenY = 220f,
                        hipLeftScreenX = 106f,
                        hipLeftScreenY = 265f,
                        hipRightScreenX = 134f,
                        hipRightScreenY = 265f,
                        screenHeightPx = 150f,
                        clearanceInsufficient = true,
                        measuredVerticalClearanceMeters = 1.85f,
                    ),
                    showAvatarSilhouette = true,
                    avatarHeightMeters = 2.0f,
                ),
            ),
        )
        val boomboxId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000420")
        val soundBlip = SoundRadarBlip(
            id = "sound:boombox",
            kind = SoundRadarBlipKind.OBJECT_SOUND,
            azimuthRad = 0f,
            elevationRad = 0f,
            distanceMeters = 4.5f,
            intensity = 0.72f,
            label = "Boombox",
            sourceId = boomboxId,
            mixerSourceKey = boomboxId,
            looping = true,
        )
        val griefIncident = GriefGuardIncident(
            id = 42L,
            targetId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000421"),
            targetType = AssetBlacklistType.OBJECT,
            offenderName = "Particle Spammer",
            reason = GriefGuardAnomalyKind.PARTICLE_FLOOD,
            detail = GriefGuardIncidentDetail.ParticleFlood(spriteCount = 900, budgetSharePercent = 65),
            timestampMs = 1_700_000_000_000L,
            regionName = "Ahern",
            position = Vec3(128f, 128f, 25f),
        )
        val tryOnState = TryOnSessionState(
            activeDemoName = "Cyber Jacket Demo",
            triedFolderIds = listOf(UUID.fromString("40000000-0000-4000-8000-000000000001")),
            baseline = TryOnOutfitSnapshot(
                capturedAtMs = 1_000L,
                baseOutfitFolderId = null,
                cofTargetIds = emptySet(),
                wearableOrderDescriptions = emptyMap(),
                wearablesBySlot = emptyMap(),
                attachmentsByItemId = emptyMap(),
                totalArcScore = 40_000,
            ),
            diff = TryOnOutfitDiff(
                attachmentDiffs = emptyList(),
                wearableDiffs = emptyList(),
                complexity = TryOnComplexitySummary(
                    baselineArc = 40_000,
                    currentArc = 52_000,
                    deltaArc = 12_000,
                    percentDelta = 30,
                ),
            ),
        )
        val autoReplaceController = ChatAutoReplaceController(
            fieldValue = TextFieldValue("@Al"),
            pendingUndo = null,
            onFieldValueChange = {},
            replaceFieldValue = {},
            onUndo = {},
            expandForSend = { it },
            resetTransientState = {},
        )
        val assistController = ChatComposerAssistController(
            mentionSuggestions = listOf(
                MentionCandidate(
                    id = UUID.fromString("30000000-0000-4000-8000-000000000104"),
                    displayName = "Alice Resident",
                    distanceMeters = 6.0,
                ),
            ),
            activeMentionQuery = null,
            emojiSuggestions = emptyList(),
            activeEmojiQuery = null,
            hasHistory = false,
            isRecalling = false,
            canRecallPrevious = false,
            canRecallNext = false,
            onFieldValueChange = {},
            handlePreviewKeyEvent = { false },
            onRecallPrevious = {},
            onRecallNext = {},
            onSelectMention = {},
            onSelectEmoji = {},
            onInsertEmoji = {},
            recordSent = {},
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = currentPalette.value,
                layout = LayoutPacks.METRO,
                highContrastOverride = highContrast.value,
            ) {
                Column(modifier = Modifier.width(360.dp)) {
                    Box(modifier = Modifier.size(360.dp, 260.dp)) {
                        ViewportGizmoOverlay(
                            stateFlow = deltaGizmoFlow,
                            visible = true,
                            onModeChange = {},
                            onCoordFrameToggle = {},
                            onSnapToggle = {},
                        )
                        ViewportGizmoOverlay(
                            stateFlow = hintGizmoFlow,
                            visible = true,
                            onModeChange = {},
                            onCoordFrameToggle = {},
                            onSnapToggle = {},
                        )
                    }
                    Box(modifier = Modifier.size(360.dp, 360.dp)) {
                        ViewportGizmoOverlay(
                            stateFlow = measureGizmoFlow,
                            visible = true,
                            onModeChange = {},
                            onCoordFrameToggle = {},
                            onSnapToggle = {},
                        )
                    }
                    WorldCaptureStatusBanner(
                        status = "Saved 360 snapshot",
                        captureInProgress = false,
                        onDismiss = {},
                    )
                    TryOnFloatingBar(
                        state = tryOnState,
                        onExpandDiff = {},
                        onRevert = {},
                        onKeep = {},
                    )
                    SoundRadarQuickMutePopover(
                        blip = soundBlip,
                        sourceKey = boomboxId,
                        overrides = SoundSourceOverrides(),
                        headerFocusRequester = remember { FocusRequester() },
                        onSetSourceGain = {},
                        onToggleSessionMute = {},
                        onOpenMixer = {},
                        onDismiss = {},
                    )
                    GriefGuardHudBanner(
                        panicShield = GriefPanicShieldState(active = false),
                        griefGuardState = GriefGuardState(
                            incidents = listOf(griefIncident),
                            latestBannerIncident = griefIncident,
                        ),
                        onOpenQuarantineTray = {},
                        onTurnOffPanicShield = {},
                        onUndoIncident = {},
                        onDismissBanner = {},
                    )
                    SafeArrivalHudBanner(
                        safeArrivalState = SafeArrivalOverrideState(
                            active = true,
                            targetRegionName = "Ahern",
                        ),
                        onRestoreNormalVisuals = {},
                    )
                    WorldChatBarBanners(
                        commandError = "Unknown slash command: /foo",
                        autoReplace = autoReplaceController,
                        composerAssist = assistController,
                        replyTranslateEnabled = false,
                        effectiveReplyLanguage = "en",
                        outgoingPreview = OutgoingTranslationPreviewState(),
                        onPickLanguage = {},
                        onCloseReplyTranslate = {},
                    )
                }
            }
        }

        val all12OverlayTags = listOf(
            "viewport_gizmo_delta_badge",
            "viewport_gizmo_measure_badge",
            "viewport_gizmo_measure_hint",
            "viewport_gizmo_clearance_badge_0",
            "viewport_gizmo_avatar_badge",
            "world_capture_status",
            "try_on_floating_bar",
            SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG,
            "world_grief_guard_banner",
            "world_safe_arrival_banner",
            "world_chat_error",
            "chat_composer_assist_strip",
        )

        for (palette in palettes) {
            for (hc in listOf(false, true)) {
                currentPalette.value = palette
                highContrast.value = hc
                composeRule.waitForIdle()
                val expectedWidth = if (hc) 2.dp else 1.dp

                for (tag in all12OverlayTags) {
                    val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
                    val widths = extractBorderWidthsDp(node.layoutInfo)
                    assertEquals(
                        "${palette.key} (highContrast=$hc) $tag must attach exactly 1 Metro viewportOverlayBorder of $expectedWidth (found=$widths)",
                        listOf(expectedWidth),
                        widths,
                    )
                }
            }
        }
    }

    @Test
    fun metroDockedChatComposerAssistStripRemainsBorderlessWhileWorldChatBarStripHasBorder() {
        val highContrast = mutableStateOf(false)
        val assistController = ChatComposerAssistController(
            mentionSuggestions = listOf(
                MentionCandidate(
                    id = UUID.fromString("30000000-0000-4000-8000-000000000104"),
                    displayName = "Alice Resident",
                    distanceMeters = 6.0,
                ),
            ),
            activeMentionQuery = null,
            emojiSuggestions = emptyList(),
            activeEmojiQuery = null,
            hasHistory = false,
            isRecalling = false,
            canRecallPrevious = false,
            canRecallNext = false,
            onFieldValueChange = {},
            handlePreviewKeyEvent = { false },
            onRecallPrevious = {},
            onRecallNext = {},
            onSelectMention = {},
            onSelectEmoji = {},
            onInsertEmoji = {},
            recordSent = {},
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("noir"),
                layout = LayoutPacks.METRO,
                highContrastOverride = highContrast.value,
            ) {
                Column(modifier = Modifier.width(360.dp)) {
                    ChatComposerAssistStrip(
                        controller = assistController,
                        modifier = Modifier.testTag("docked_assist_strip_wrapper"),
                    )
                    ChatComposerAssistStrip(
                        controller = assistController,
                        surfaceRole = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        modifier = Modifier.testTag("floating_assist_strip_wrapper"),
                    )
                }
            }
        }

        for (hc in listOf(false, true)) {
            highContrast.value = hc
            composeRule.waitForIdle()
            val dockedNode = composeRule.onNodeWithTag("docked_assist_strip_wrapper", useUnmergedTree = true)
                .fetchSemanticsNode()
            val floatingNode = composeRule.onNodeWithTag("floating_assist_strip_wrapper", useUnmergedTree = true)
                .fetchSemanticsNode()

            assertEquals(
                "Docked ChatComposerAssistStrip (TILE) must remain borderless in Metro (highContrast=$hc)",
                emptyList<Dp>(),
                extractBorderWidthsDp(dockedNode.layoutInfo),
            )
            val expectedWidth = if (hc) 2.dp else 1.dp
            assertEquals(
                "Floating ChatComposerAssistStrip (VIEWPORT_OVERLAY) must attach $expectedWidth border in Metro (highContrast=$hc)",
                listOf(expectedWidth),
                extractBorderWidthsDp(floatingNode.layoutInfo),
            )
        }
    }

    @Test
    fun metroDockedChatBannersRemainBorderlessWhileFloatingWorldChatBannersHaveBorder() {
        val highContrast = mutableStateOf(false)
        val pendingEdit = AutoReplaceEdit(
            text = "on my way ",
            cursorPosition = 10,
            replacementStart = 0,
            replacementEnd = 9,
            originalKeyword = "omw",
            replacementText = "on my way",
            listName = "Default",
            originalText = "omw ",
            originalCursorPosition = 4,
        )
        val previewState = OutgoingTranslationPreviewState(
            translatedText = "Hola desde Ahern",
            sourceText = "Hello from Ahern",
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("noir"),
                layout = LayoutPacks.METRO,
                highContrastOverride = highContrast.value,
            ) {
                Column(modifier = Modifier.width(360.dp)) {
                    ChatAutoReplaceUndoBanner(
                        edit = pendingEdit,
                        onUndo = {},
                        modifier = Modifier.testTag("docked_autoreplace_undo_wrapper"),
                    )
                    ChatAutoReplaceUndoBanner(
                        edit = pendingEdit,
                        onUndo = {},
                        surfaceRole = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        modifier = Modifier.testTag("floating_autoreplace_undo_wrapper"),
                    )
                    OutgoingTranslationPreviewStrip(
                        replyLanguageCode = "es",
                        previewState = previewState,
                        onPickLanguage = {},
                        onClose = {},
                        modifier = Modifier.testTag("docked_translation_preview_wrapper"),
                    )
                    OutgoingTranslationPreviewStrip(
                        replyLanguageCode = "es",
                        previewState = previewState,
                        onPickLanguage = {},
                        onClose = {},
                        surfaceRole = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        modifier = Modifier.testTag("floating_translation_preview_wrapper"),
                    )
                }
            }
        }

        for (hc in listOf(false, true)) {
            highContrast.value = hc
            composeRule.waitForIdle()
            val expectedWidth = if (hc) 2.dp else 1.dp

            val dockedUndoNode = composeRule.onNodeWithTag("docked_autoreplace_undo_wrapper", useUnmergedTree = true)
                .fetchSemanticsNode()
            val floatingUndoNode = composeRule.onNodeWithTag("floating_autoreplace_undo_wrapper", useUnmergedTree = true)
                .fetchSemanticsNode()
            val dockedPreviewNode = composeRule.onNodeWithTag("docked_translation_preview_wrapper", useUnmergedTree = true)
                .fetchSemanticsNode()
            val floatingPreviewNode = composeRule.onNodeWithTag("floating_translation_preview_wrapper", useUnmergedTree = true)
                .fetchSemanticsNode()

            assertEquals(
                "Docked ChatAutoReplaceUndoBanner (CARD) must remain borderless in Metro (highContrast=$hc)",
                emptyList<Dp>(),
                extractBorderWidthsDp(dockedUndoNode.layoutInfo),
            )
            assertEquals(
                "Floating ChatAutoReplaceUndoBanner (VIEWPORT_OVERLAY) must attach $expectedWidth border in Metro (highContrast=$hc)",
                listOf(expectedWidth),
                extractBorderWidthsDp(floatingUndoNode.layoutInfo),
            )
            assertEquals(
                "Docked OutgoingTranslationPreviewStrip (CARD) must remain borderless in Metro (highContrast=$hc)",
                emptyList<Dp>(),
                extractBorderWidthsDp(dockedPreviewNode.layoutInfo),
            )
            assertEquals(
                "Floating OutgoingTranslationPreviewStrip (VIEWPORT_OVERLAY) must attach $expectedWidth border in Metro (highContrast=$hc)",
                listOf(expectedWidth),
                extractBorderWidthsDp(floatingPreviewNode.layoutInfo),
            )
        }
    }

    @Test
    fun brutalistAndMetroOutgoingTranslationPreviewStripRespectsDockedVsFloatingBorderContract() {
        val currentLayout = mutableStateOf(LayoutPacks.BRUTALIST)
        val highContrast = mutableStateOf(false)
        val previewState = OutgoingTranslationPreviewState(
            translatedText = "Hola desde Ahern",
            sourceText = "Hello from Ahern",
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("noir"),
                layout = currentLayout.value,
                highContrastOverride = highContrast.value,
            ) {
                Column(modifier = Modifier.width(360.dp)) {
                    OutgoingTranslationPreviewStrip(
                        replyLanguageCode = "es",
                        previewState = previewState,
                        onPickLanguage = {},
                        onClose = {},
                        modifier = Modifier.testTag("docked_translation_preview_contract"),
                    )
                    OutgoingTranslationPreviewStrip(
                        replyLanguageCode = "es",
                        previewState = previewState,
                        onPickLanguage = {},
                        onClose = {},
                        surfaceRole = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        modifier = Modifier.testTag("floating_translation_preview_contract"),
                    )
                }
            }
        }

        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.METRO)) {
            currentLayout.value = pack
            for (hc in listOf(false, true)) {
                highContrast.value = hc
                composeRule.waitForIdle()
                val expectedFloatingWidth = if (hc) 2.dp else 1.dp

                val dockedNode = composeRule.onNodeWithTag("docked_translation_preview_contract", useUnmergedTree = true)
                    .fetchSemanticsNode()
                val floatingNode = composeRule.onNodeWithTag("floating_translation_preview_contract", useUnmergedTree = true)
                    .fetchSemanticsNode()

                assertEquals(
                    "Docked OutgoingTranslationPreviewStrip (CARD) must have zero four-sided borders in ${pack.key} (highContrast=$hc)",
                    emptyList<Dp>(),
                    extractBorderWidthsDp(dockedNode.layoutInfo),
                )
                assertEquals(
                    "Floating OutgoingTranslationPreviewStrip (VIEWPORT_OVERLAY) must retain $expectedFloatingWidth border in ${pack.key} (highContrast=$hc)",
                    listOf(expectedFloatingWidth),
                    extractBorderWidthsDp(floatingNode.layoutInfo),
                )
                assertEquals(
                    "Only the docked OutgoingTranslationPreviewStrip should render a leading divider in ${pack.key} (highContrast=$hc)",
                    1,
                    composeRule.onAllNodesWithTag("chat_outgoing_translation_preview_divider", useUnmergedTree = true)
                        .fetchSemanticsNodes().size,
                )
            }
        }
    }

    @Test
    fun metroVisualLensCropTerrainBrushAndDictationOverlaysAttachViewportOverlayBorder() {
        val palettes = listOf(
            Palettes.byKey("noir"),
            Palettes.ALL.first { it.light },
        )
        val currentPalette = mutableStateOf(palettes.first())
        val highContrast = mutableStateOf(false)
        val snapshotBitmap = createBitmap(64, 64, Bitmap.Config.ARGB_8888).asImageBitmap()
        val terrainBrushFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                terrainBrush = ProjectedTerrainBrushRing(
                    centerWorld = Vec3(128f, 128f, 25f),
                    centerScreenX = 180f,
                    centerScreenY = 180f,
                    radiusMeters = 4.0f,
                    outerRingPoints = listOf(140f to 180f, 180f to 140f, 220f to 180f, 180f to 220f),
                    innerRingPoints = listOf(160f to 180f, 180f to 160f, 200f to 180f, 180f to 200f),
                    actionLabel = "Raise",
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = currentPalette.value,
                layout = LayoutPacks.METRO,
                highContrastOverride = highContrast.value,
            ) {
                Column(modifier = Modifier.width(360.dp)) {
                    Box(modifier = Modifier.size(360.dp, 320.dp)) {
                        VisualLensCropOverlay(
                            snapshotImage = snapshotBitmap,
                            cropRect = NormalizedCropRect(0.2f, 0.25f, 0.8f, 0.75f),
                            onCropChange = {},
                            onConfirmScan = {},
                            onRecapture = {},
                            onCancel = {},
                        )
                    }
                    Box(modifier = Modifier.size(360.dp, 240.dp)) {
                        ViewportGizmoOverlay(
                            stateFlow = terrainBrushFlow,
                            visible = true,
                            onModeChange = {},
                            onCoordFrameToggle = {},
                            onSnapToggle = {},
                        )
                    }
                    WorldChatDictationStatusBanner(
                        listeningState = DictationState.Listening(
                            partialText = "",
                            voiceMicTemporarilyMuted = false,
                        ),
                    )
                }
            }
        }

        val overlayTags = listOf(
            "visual_lens_crop_header",
            "visual_lens_crop_action_bar",
            "viewport_terrain_brush_badge",
            "world_chat_dictate_status",
        )

        for (palette in palettes) {
            for (hc in listOf(false, true)) {
                currentPalette.value = palette
                highContrast.value = hc
                composeRule.waitForIdle()
                val expectedWidth = if (hc) 2.dp else 1.dp

                for (tag in overlayTags) {
                    val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
                    val widths = extractBorderWidthsDp(node.layoutInfo)
                    assertEquals(
                        "${palette.key} (highContrast=$hc) $tag must attach exactly 1 Metro viewportOverlayBorder of $expectedWidth (found=$widths)",
                        listOf(expectedWidth),
                        widths,
                    )
                }
            }
        }
    }

    private fun extractBorderWidthsDp(layoutNode: Any): List<Dp> {
        val modifierInfoMethod = layoutNode.javaClass.methods.firstOrNull {
            it.name == "getModifierInfo" && it.parameterCount == 0
        }
        val modifierInfos = modifierInfoMethod?.invoke(layoutNode) as? List<*> ?: return emptyList()
        return modifierInfos.mapNotNull { entry ->
            if (entry == null) return@mapNotNull null
            val modMethod = entry.javaClass.methods.firstOrNull {
                it.name == "getModifier" && it.parameterCount == 0
            }
            val modifier = modMethod?.invoke(entry) ?: return@mapNotNull null
            if (!modifier.javaClass.simpleName.contains("Border")) return@mapNotNull null
            generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .flatMap { it.declaredFields.asSequence() }
                .firstOrNull { field ->
                    field.name.startsWith("width") &&
                        (field.type == Float::class.javaPrimitiveType || field.type == Float::class.javaObjectType)
                }
                ?.let { field ->
                    field.isAccessible = true
                    (field.get(modifier) as? Float)?.dp
                }
        }
    }

    private fun collectNodeModifierClassNames(layoutNode: Any): List<String> {
        val modifierInfoMethod = layoutNode.javaClass.methods.firstOrNull {
            it.name == "getModifierInfo" && it.parameterCount == 0
        }
        val modifierInfos = modifierInfoMethod?.invoke(layoutNode) as? List<*> ?: return emptyList()
        return modifierInfos.mapNotNull { entry ->
            if (entry == null) return@mapNotNull null
            val modMethod = entry.javaClass.methods.firstOrNull {
                it.name == "getModifier" && it.parameterCount == 0
            }
            modMethod?.invoke(entry)?.javaClass?.simpleName
        }
    }

    private fun collectDirectChildrenModifierClassNames(layoutNode: Any): List<String> {
        val childrenMethod = layoutNode.javaClass.methods.firstOrNull {
            (it.name == "getChildren" || it.name.startsWith("getChildren\$")) && it.parameterCount == 0
        }
        val children = childrenMethod?.invoke(layoutNode) as? List<*> ?: return emptyList()
        return children.filterNotNull().flatMap(::collectNodeModifierClassNames)
    }

    private fun countFrostedShaderModifiersInSubtree(root: SemanticsNode): Int {
        val seenLayoutNodes = mutableSetOf<Any>()
        var count = 0
        fun visitLayoutNode(layoutNode: Any) {
            if (!seenLayoutNodes.add(layoutNode)) return
            val modifierInfoMethod = layoutNode.javaClass.methods.firstOrNull {
                it.name == "getModifierInfo" && it.parameterCount == 0
            }
            val modifierInfos = modifierInfoMethod?.invoke(layoutNode) as? List<*>
            if (modifierInfos != null) {
                for (entry in modifierInfos) {
                    if (entry == null) continue
                    val modMethod = entry.javaClass.methods.firstOrNull {
                        it.name == "getModifier" && it.parameterCount == 0
                    }
                    val modifier = modMethod?.invoke(entry) ?: continue
                    val name = modifier.javaClass.simpleName
                    if (name == "ThemedLiquidGlassElement" || name == "LiquidGlassSurfaceElement") {
                        count += 1
                    }
                }
            }
            val childrenMethod = layoutNode.javaClass.methods.firstOrNull {
                (it.name == "getChildren" || it.name.startsWith("getChildren\$")) && it.parameterCount == 0
            }
            val children = childrenMethod?.invoke(layoutNode) as? List<*>
            children?.filterNotNull()?.forEach(::visitLayoutNode)
        }
        visitLayoutNode(root.layoutInfo)
        return count
    }

    private fun extractModifierShadowElevations(modifiers: List<Modifier>): List<Float> = modifiers.mapNotNull { modifier ->
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .firstOrNull { field ->
                field.name == "shadowElevation" &&
                    (field.type == Float::class.javaPrimitiveType || field.type == Float::class.javaObjectType)
            }
            ?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Float
            }
    }

    private fun captureNodeBitmap(rootView: View, tag: String): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    private fun Bitmap.pixelColor(x: Int, y: Int): Color = Color(getPixel(x, y))

    private fun assertColorClose(
        message: String,
        expected: Color,
        actual: Color,
        tolerance: Float = 0.03f,
    ) {
        val dr = abs(expected.red - actual.red)
        val dg = abs(expected.green - actual.green)
        val db = abs(expected.blue - actual.blue)
        assertTrue(
            "$message: expected=$expected actual=$actual (dr=$dr, dg=$dg, db=$db)",
            dr <= tolerance && dg <= tolerance && db <= tolerance,
        )
    }

    private fun assertColorsDiffer(
        message: String,
        first: Color,
        second: Color,
        minDelta: Float = 0.04f,
    ) {
        val maxDelta = maxOf(
            abs(first.red - second.red),
            abs(first.green - second.green),
            abs(first.blue - second.blue),
        )
        assertTrue(
            "$message: first=$first second=$second (maxDelta=$maxDelta <= $minDelta)",
            maxDelta > minDelta,
        )
    }
}
