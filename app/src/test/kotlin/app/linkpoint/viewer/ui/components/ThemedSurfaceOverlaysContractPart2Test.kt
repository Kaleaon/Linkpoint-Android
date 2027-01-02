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
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.MoreProfileCard
import app.linkpoint.viewer.ui.resolveMoreHubChromeConfig
import app.linkpoint.viewer.ui.resolveWorldChatBarSurfaceConfig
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
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedSurfaceOverlaysContractPart2Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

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
