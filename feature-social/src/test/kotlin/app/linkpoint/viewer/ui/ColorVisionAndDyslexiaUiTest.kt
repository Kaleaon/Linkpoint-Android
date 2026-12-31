package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AltitudeRelation
import app.linkpoint.core.scene.MiniMapAvatarPip
import app.linkpoint.core.scene.MiniMapRelationshipKind
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.theme.ColorVisionMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.PackFontRegistry
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.ui.components.PresenceMarkerKind
import app.linkpoint.viewer.ui.components.PresenceMarkerShapeKey
import app.linkpoint.viewer.ui.components.PresenceStatusMarker
import app.linkpoint.viewer.ui.components.ReaderTypographyScopedBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class ColorVisionAndDyslexiaUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun minimapAndGizmoColorsResolveCvdSafePaletteWhenColorVisionModeActive() {
        val darkPalette = Palettes.byKey("dark")
        val csOff = buildLinkpointColorScheme(
            palette = darkPalette,
            layout = LayoutPacks.DEFAULT,
            colorVisionMode = ColorVisionMode.OFF,
        )
        val lpOff = buildLinkpointExtraColors(
            palette = darkPalette,
            layout = LayoutPacks.DEFAULT,
            scheme = csOff,
            colorVisionMode = ColorVisionMode.OFF,
        )
        val csDeutan = buildLinkpointColorScheme(
            palette = darkPalette,
            layout = LayoutPacks.DEFAULT,
            colorVisionMode = ColorVisionMode.DEUTERANOPIA,
        )
        val lpDeutan = buildLinkpointExtraColors(
            palette = darkPalette,
            layout = LayoutPacks.DEFAULT,
            scheme = csDeutan,
            colorVisionMode = ColorVisionMode.DEUTERANOPIA,
        )

        val defaultGizmo = resolveViewportGizmoColors(
            colorScheme = csOff,
            extra = lpOff,
            colorVisionMode = ColorVisionMode.OFF,
        )
        val deutanGizmo = resolveViewportGizmoColors(
            colorScheme = csDeutan,
            extra = lpDeutan,
            colorVisionMode = ColorVisionMode.DEUTERANOPIA,
        )
        assertNotEquals(defaultGizmo.axisColorX, deutanGizmo.axisColorX)
        assertNotEquals(defaultGizmo.axisColorY, deutanGizmo.axisColorY)
        assertNotEquals(defaultGizmo.avatarOkColor, deutanGizmo.avatarOkColor)
        assertNotEquals(defaultGizmo.blockedTerrainRingColor, deutanGizmo.blockedTerrainRingColor)

        val customPip = MiniMapAvatarPip(
            id = UUID.randomUUID(),
            name = "Alex",
            x = 128f,
            y = 128f,
            z = 25f,
            altitude = AltitudeRelation.LEVEL,
            relationship = MiniMapRelationshipKind.FRIEND,
            customColorArgb = 0xFF00C853L,
        )
        val pipOff = resolveMiniMapPipColor(
            pip = customPip,
            friendColor = lpOff.ok,
            blockedColor = csOff.error,
            residentColor = csOff.onSurface,
            haloColor = csOff.surface,
            colorVisionMode = ColorVisionMode.OFF,
        )
        val pipProtan = resolveMiniMapPipColor(
            pip = customPip,
            friendColor = lpOff.ok,
            blockedColor = csOff.error,
            residentColor = csOff.onSurface,
            haloColor = csOff.surface,
            colorVisionMode = ColorVisionMode.PROTANOPIA,
        )
        assertNotEquals(pipOff, pipProtan)

        val radarOff = resolveMinimapRadarContrastColors(
            colorScheme = csOff,
            extra = lpOff,
            mapPalette = lpOff.mapCartographicPalette(),
            highContrast = false,
            colorVisionMode = ColorVisionMode.OFF,
        )
        val radarDeutan = resolveMinimapRadarContrastColors(
            colorScheme = csDeutan,
            extra = lpDeutan,
            mapPalette = lpDeutan.mapCartographicPalette(),
            highContrast = false,
            colorVisionMode = ColorVisionMode.DEUTERANOPIA,
        )
        assertNotEquals(radarOff.shoutRingColor, radarDeutan.shoutRingColor)
    }

    @Test
    fun imPresenceMarkersExposeDistinctGeometricShapesAcrossColorVisionModes() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("dark"),
                layout = LayoutPacks.DEFAULT,
                colorVisionMode = ColorVisionMode.DEUTERANOPIA,
            ) {
                val cs = MaterialTheme.colorScheme
                val extra = LocalLinkpoint.current
                Column {
                    PresenceStatusMarker(
                        kind = PresenceMarkerKind.ONLINE,
                        color = extra.ok,
                        contentDescription = "Online",
                        modifier = Modifier.testTag("marker_online"),
                    )
                    PresenceStatusMarker(
                        kind = PresenceMarkerKind.BLOCKED,
                        color = cs.error,
                        contentDescription = "Blocked",
                        modifier = Modifier.testTag("marker_blocked"),
                    )
                    PresenceStatusMarker(
                        kind = PresenceMarkerKind.OFFLINE,
                        color = cs.outline,
                        contentDescription = "Offline",
                        modifier = Modifier.testTag("marker_offline"),
                    )
                }
            }
        }

        composeRule.onNodeWithTag("marker_online")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PresenceMarkerShapeKey, PresenceMarkerKind.ONLINE))
        composeRule.onNodeWithTag("marker_blocked")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PresenceMarkerShapeKey, PresenceMarkerKind.BLOCKED))
        composeRule.onNodeWithTag("marker_offline")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PresenceMarkerShapeKey, PresenceMarkerKind.OFFLINE))
    }

    @Test
    fun dyslexiaReadingModeUpdatesChatAndReaderTypographyWithoutClipping() {
        val baseBody = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
        val scaledNormal = baseBody.scaledBy(ChatFontSize.LARGE, minMetadataDp = 0, dyslexiaReadingModeEnabled = false)
        val scaledDyslexia = baseBody.scaledBy(ChatFontSize.LARGE, minMetadataDp = 0, dyslexiaReadingModeEnabled = true)
        assertEquals(PackFontRegistry.ATKINSON_HYPERLEGIBLE_NEXT, scaledDyslexia.fontFamily)
        assertEquals(scaledNormal.fontSize.value, scaledDyslexia.fontSize.value, 0.001f)
        assertTrue(scaledDyslexia.lineHeight.value >= scaledDyslexia.fontSize.value * 1.5f)
        assertTrue(scaledDyslexia.letterSpacing.value / scaledDyslexia.fontSize.value >= 0.08f)

        var capturedScopedStyle: TextStyle? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("dark"),
                layout = LayoutPacks.DEFAULT,
                dyslexiaReadingModeEnabled = true,
            ) {
                Column {
                    ReaderTypographyScopedBody(
                        enabled = true,
                        largeText = false,
                        dyslexiaReadingModeEnabled = true,
                    ) {
                        capturedScopedStyle = MaterialTheme.typography.bodyMedium
                        Text(
                            text = "Welcome to Bellisseria Harbor. Please keep build clearance above 2.5m near the pier.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("notecard_body_sample"),
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("notecard_body_sample").assertIsDisplayed()

        val resolved = requireNotNull(capturedScopedStyle)
        assertEquals(PackFontRegistry.ATKINSON_HYPERLEGIBLE_NEXT, resolved.fontFamily)
        assertTrue(resolved.lineHeight.value >= resolved.fontSize.value * 1.5f)
        assertTrue(resolved.letterSpacing.value / resolved.fontSize.value in 0.08f..0.12f)
    }

    @Test
    fun displayAccessibilitySettingsSectionsRenderAndUpdateSelectionOnCompactWidth() {
        var selectedMode by mutableStateOf(ColorVisionMode.OFF)
        var dyslexiaEnabled by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("dark"),
                layout = LayoutPacks.DEFAULT,
                colorVisionMode = selectedMode,
                dyslexiaReadingModeEnabled = dyslexiaEnabled,
            ) {
                Column {
                    DisplayAccessibilityColorVisionSection(
                        colorVisionMode = selectedMode,
                        onSelectMode = { selectedMode = it },
                    )
                    DisplayAccessibilityDyslexiaSection(
                        dyslexiaReadingModeEnabled = dyslexiaEnabled,
                        onToggle = { dyslexiaEnabled = it },
                    )
                }
            }
        }

        for (mode in ColorVisionMode.entries) {
            composeRule.onNodeWithTag("settings_color_vision_mode_${mode.storageKey}").assertIsDisplayed()
        }
        composeRule.onNodeWithTag("settings_color_vision_preview").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_color_vision_preview_online").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_color_vision_preview_blocked").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_color_vision_preview_offline").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_color_vision_preview_clearance_ok").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_color_vision_preview_blocked_area").assertIsDisplayed()

        composeRule.onNodeWithTag("settings_color_vision_mode_deuteranopia").performClick()
        assertEquals(ColorVisionMode.DEUTERANOPIA, selectedMode)

        composeRule.onNodeWithTag("settings_dyslexia_reading_mode_toggle").assertIsDisplayed().performClick()
        assertTrue(dyslexiaEnabled)
        composeRule.onNodeWithTag("settings_dyslexia_reading_mode_preview_sample").assertIsDisplayed()
    }
}
