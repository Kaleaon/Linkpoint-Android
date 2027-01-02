package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.ui.poser.PoserSilhouettePickerSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppCanvasStrokeTokenMigrationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun appCanvasStrokeTokensObeyTerminalAndHighContrastContracts() {
        val ink = Palettes.byKey("ink")
        val termStdCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdLook = LookResolver.resolve(LayoutPacks.TERMINAL, termStdCs, termStdExtra, highContrast = false)

        assertEquals(termStdCs.primary, termStdLook.wireframeInactiveBorderColor(termStdCs))
        assertTrue(
            "Wireframe Terminal theme must suppress Phototools radial glow halo",
            termStdLook.usesWireframeChromePolicy || termStdLook.highContrast,
        )
        listOf(1.dp, 1.2.dp, 1.25.dp, 1.3.dp, 1.4.dp, 1.5.dp, 1.6.dp, 1.75.dp, 2.dp, 2.25.dp, 2.5.dp).forEach { base ->
            assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, base))
        }

        val termHcCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcLook = LookResolver.resolve(LayoutPacks.TERMINAL, termHcCs, termHcExtra, highContrast = true)

        assertEquals(termHcCs.primary, termHcLook.wireframeInactiveBorderColor(termHcCs))
        assertTrue(
            "Terminal High Contrast theme must suppress Phototools radial glow halo",
            termHcLook.usesWireframeChromePolicy || termHcLook.highContrast,
        )
        listOf(1.dp, 1.2.dp, 1.25.dp, 1.3.dp, 1.4.dp, 1.5.dp, 1.6.dp, 1.75.dp, 2.dp, 2.25.dp, 2.5.dp).forEach { base ->
            assertTrue(
                "Expected >= 2.dp for base=$base in Terminal HC",
                resolveThemedCanvasStrokeWidth(termHcLook, base) >= 2.dp,
            )
        }

        val stdCs = buildLinkpointColorScheme(ink, LayoutPacks.POLISHED, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(ink, LayoutPacks.POLISHED, highContrast = false)
        val stdLook = LookResolver.resolve(LayoutPacks.POLISHED, stdCs, stdExtra, highContrast = false)

        assertFalse(
            "Standard non-wireframe theme preserves Phototools radial glow halo",
            stdLook.usesWireframeChromePolicy || stdLook.highContrast,
        )
        assertEquals(1.2.dp, resolveThemedCanvasStrokeWidth(stdLook, 1.2.dp))
        assertEquals(1.25.dp, resolveThemedCanvasStrokeWidth(stdLook, 1.25.dp))
        assertEquals(1.3.dp, resolveThemedCanvasStrokeWidth(stdLook, 1.3.dp))
        assertEquals(1.75.dp, resolveThemedCanvasStrokeWidth(stdLook, 1.75.dp))
        assertEquals(2.25.dp, resolveThemedCanvasStrokeWidth(stdLook, 2.25.dp))
    }

    @Test
    fun poserSilhouettePickerComposesInTerminalHighContrastMode() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = true,
            ) {
                PoserSilhouettePickerSection(
                    poseState = AvatarPoseState(),
                    selectedBone = "mPelvis",
                    ikMode = false,
                    groundedFeet = emptySet(),
                    onIkModeChange = {},
                    onToggleFootGrounded = { _, _ -> },
                    onSelectBoneAndGroup = { _, _ -> },
                    onApplyBoneRotations = {},
                    onPelvisHeightChange = {},
                    onCommitPoseEdit = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_body_silhouette_canvas").assertIsDisplayed()
    }

    @Test
    fun phototoolsStudioLightRigComposesInTerminalHighContrastMode() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = true,
            ) {
                PhototoolsStudioLightRigSection(
                    studioLight = StudioLightState(enabled = true),
                    thermalCapActive = false,
                    onStudioLightChange = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_studio_orbit_pad").assertIsDisplayed()
    }
}
