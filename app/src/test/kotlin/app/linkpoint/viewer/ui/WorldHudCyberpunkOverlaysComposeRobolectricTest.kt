package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AltitudeRelation
import app.linkpoint.core.scene.MiniMapAvatarPip
import app.linkpoint.core.scene.MiniMapRelationshipKind
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.world.ViewportHoverTarget
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose and token-resolution tests for World HUD overlays under
 * [LayoutPacks.CYBERPUNK], [LayoutPacks.METRO], and [LayoutPacks.POLISHED].
 */
@RunWith(RobolectricTestRunner::class)
class WorldHudCyberpunkOverlaysComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun cornerModeResolvesChamferSharpAndRoundedAcrossCanonicalPacks() {
        assertEquals(
            WorldHudCanvasCornerMode.CHAMFER,
            resolveWorldHudCanvasCornerMode(LayoutPacks.CYBERPUNK),
        )
        assertEquals(
            WorldHudCanvasCornerMode.SHARP,
            resolveWorldHudCanvasCornerMode(LayoutPacks.METRO),
        )
        assertEquals(
            WorldHudCanvasCornerMode.ROUNDED,
            resolveWorldHudCanvasCornerMode(LayoutPacks.POLISHED),
        )
    }

    @Test
    fun setWorldHudChamferedRectReusesPathAndClampsCutToBounds() {
        val path = Path()
        path.setWorldHudChamferedRect(left = 10f, top = 20f, width = 100f, height = 40f, cutPx = 6f)
        val bounds = path.getBounds()
        assertEquals(10f, bounds.left, 0.01f)
        assertEquals(20f, bounds.top, 0.01f)
        assertEquals(110f, bounds.right, 0.01f)
        assertEquals(60f, bounds.bottom, 0.01f)

        // Reuse the same Path instance with a different rect and oversized cut to verify reset() + clamping.
        path.setWorldHudChamferedRect(left = 4f, top = 8f, width = 20f, height = 12f, cutPx = 50f)
        val reusedBounds = path.getBounds()
        assertEquals(4f, reusedBounds.left, 0.01f)
        assertEquals(8f, reusedBounds.top, 0.01f)
        assertEquals(24f, reusedBounds.right, 0.01f)
        assertEquals(20f, reusedBounds.bottom, 0.01f)
    }

    @Test
    fun viewportHoverTooltipOverlayRendersAcrossCyberpunkMetroAndPolishedPacks() {
        val targetFlow = MutableStateFlow<ViewportHoverTarget?>(
            ViewportHoverTarget(
                label = "Cyberpunk Terminal",
                screenX = 180f,
                screenY = 260f,
            ),
        )
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var visible by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layoutPack,
            ) {
                Box(modifier = Modifier.size(400.dp)) {
                    ViewportHoverTooltipOverlay(
                        hoveredTargetFlow = targetFlow,
                        visible = visible,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.METRO }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertExists()

        composeRule.runOnUiThread { visible = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertDoesNotExist()
    }

    @Test
    fun projectedWorldLabelOverlayRendersNameplateHoverTextAndBubbleAcrossCyberpunkMetroAndPolished() {
        val labelsFlow = MutableStateFlow(
            listOf(
                ProjectedWorldLabel(
                    localId = 10L,
                    kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                    text = "Vex Orion",
                    secondaryText = "6.2 m",
                    screenX = 200f,
                    screenY = 240f,
                    distanceMeters = 6.2f,
                ),
                ProjectedWorldLabel(
                    localId = 10L,
                    kind = ProjectedWorldLabelKind.CHAT_BUBBLE,
                    text = "Jacking into the grid now.",
                    screenX = 200f,
                    screenY = 190f,
                    distanceMeters = 6.2f,
                    alpha = 0.90f,
                ),
                ProjectedWorldLabel(
                    localId = 11L,
                    kind = ProjectedWorldLabelKind.HOVER_TEXT,
                    text = "Click to teleport\nSector 7G",
                    screenX = 300f,
                    screenY = 320f,
                    distanceMeters = 4.5f,
                    textColorArgb = 0xFF00E5FF.toInt(),
                ),
            ),
        )
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layoutPack,
            ) {
                Box(modifier = Modifier.size(400.dp)) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = labelsFlow,
                        visible = true,
                        allowAvatarNames = true,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.METRO }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()
    }

    @Test
    fun worldHudSafeRectGuideRendersAcrossCyberpunkMetroAndPolishedPacks() {
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        val settings = HudOverlayLayoutSettings(
            horizontalPadding = 0.08f,
            topPadding = 0.10f,
            bottomPadding = 0.12f,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layoutPack,
            ) {
                Box(modifier = Modifier.size(400.dp)) {
                    World3dHudSafeRectGuide(hudOverlayLayout = settings)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_hud_safe_rect_guide").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.METRO }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_safe_rect_guide").assertExists()

        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_safe_rect_guide").assertExists()
    }

    @Test
    fun minimapResidentCalloutUsesContrastVerifiedPanelBorderUnderCyberpunkAndPolished() {
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var capturedLook: ResolvedLook? = null
        var capturedOutline: Color = Color.Unspecified
        var dismissClicks = 0
        val pip = MiniMapAvatarPip(
            id = UUID.fromString("00000000-0000-0000-0000-000000000042"),
            name = "Nova Vance",
            x = 132f,
            y = 140f,
            z = 28f,
            altitude = AltitudeRelation.ABOVE,
            relationship = MiniMapRelationshipKind.FRIEND,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layoutPack,
            ) {
                capturedLook = LocalLinkpointLook.current
                capturedOutline = MaterialTheme.colorScheme.outlineVariant
                MinimapResidentCalloutPill(
                    pip = pip,
                    distanceMeters = 14,
                    selfPosZ = 25f,
                    rlvaCanShowNames = true,
                    rlvaCanShowLocation = true,
                    isTracked = false,
                    activeMarkColor = null,
                    onWalk = {},
                    onTeleport = {},
                    onFocusAvatar = {},
                    onOpenProfile = {},
                    onStartIm = {},
                    onToggleTracking = {},
                    onSetMarkColor = {},
                    onClearMarkColor = {},
                    onDismiss = { dismissClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("minimap_resident_callout").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("minimap_callout_dismiss_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissClicks)

        val cyberpunkLook = requireNotNull(capturedLook)
        val cyberpunkBorder = resolveMinimapCalloutBorder(cyberpunkLook, capturedOutline)
        assertNotNull("Cyberpunk look must provide a non-null panelBorder", cyberpunkLook.panelBorder)
        assertEquals(cyberpunkLook.panelBorder, cyberpunkBorder)
        val borderColor = (cyberpunkBorder.brush as? SolidColor)?.value
        assertNotNull("Cyberpunk panelBorder must use a SolidColor brush", borderColor)
        val surfaceColor = resolveMinimapCalloutSurface(cyberpunkLook, Color.Black)
        assertEquals(cyberpunkLook.panelSurface, surfaceColor)
        val contrast = ColorContrast.contrastRatio(
            requireNotNull(borderColor),
            surfaceColor.copy(alpha = 1f),
        )
        assertTrue(
            "Cyberpunk minimap_resident_callout border contrast ($contrast) must meet WCAG 2.2 AA chrome (>= 3.0:1)",
            contrast >= ColorContrast.WCAG_AA_CHROME,
        )

        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_resident_callout").assertIsDisplayed()
        val polishedLook = requireNotNull(capturedLook)
        val polishedBorder = resolveMinimapCalloutBorder(polishedLook, capturedOutline)
        assertTrue(polishedBorder.width >= 1.dp)
    }

    @Test
    fun worldMinimapOverlayRendersUnderCyberpunkAndPolishedPacks() {
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layoutPack,
            ) {
                WorldMinimapOverlay(
                    state = MiniMapState(visible = true),
                    selfPos = Vec3(128f, 128f, 25f),
                    selfId = null,
                    cameraYawRad = 0f,
                    nearbyAvatars = emptyList(),
                    rlvaCanShowMinimap = true,
                    rlvaCanShowLocation = true,
                    onTapWalk = { _, _ -> },
                    onLongPressTeleport = { _, _ -> },
                    onCycleZoom = {},
                    onToggleRotate = {},
                    onClose = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_minimap_overlay").assertIsDisplayed()
        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_minimap_overlay").assertIsDisplayed()
    }
}
