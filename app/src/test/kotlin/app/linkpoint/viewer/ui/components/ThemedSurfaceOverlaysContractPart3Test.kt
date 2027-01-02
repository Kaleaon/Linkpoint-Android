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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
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
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.SafeArrivalOverrideState
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.TryOnSessionState
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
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
import app.linkpoint.viewer.ui.NavDestination
import app.linkpoint.viewer.ui.OutgoingTranslationPreviewState
import app.linkpoint.viewer.ui.OutgoingTranslationPreviewStrip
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
class ThemedSurfaceOverlaysContractPart3Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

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
}
