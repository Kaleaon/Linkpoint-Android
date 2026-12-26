package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port")
class BuildStudioMaterialSwatchComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testSwatch(
        label: String,
        pinned: Boolean = false,
        pbr: Boolean = false,
    ): MaterialSwatch = MaterialSwatch(
        label = label,
        pinned = pinned,
        faceAppearance = CopiedFaceParameters(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(0.75f, 0.55f, 0.35f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            offsetU = 0f,
            offsetV = 0f,
            rotation = 0f,
            glow = 0f,
            fullbright = false,
            bumpiness = 0,
            shininess = 0,
            texGen = FaceAppearance.TEX_GEN_DEFAULT,
        ),
        pbrOverride = if (pbr) {
            GltfMaterial(
                baseColor = floatArrayOf(0.8f, 0.6f, 0.2f, 1f),
                metallicFactor = 0.85f,
                roughnessFactor = 0.2f,
            )
        } else {
            null
        },
    )

    @Test
    fun swatchTrayRendersControlsAt48dpTouchTargetsAndDispatchesCallbacks() {
        val swatchA = testSwatch("Brushed Brass", pinned = false, pbr = true)
        val swatchB = testSwatch("Oak Plank", pinned = true, pbr = false)
        var swatches by mutableStateOf(listOf(swatchA, swatchB))
        var channels by mutableStateOf(MaterialSwatchApplyChannels())
        var pickFaceClicks = 0
        var saveClicks = 0
        var appliedSwatch: MaterialSwatch? = null
        var pinnedId: UUID? = null
        var removedId: UUID? = null
        var clearClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                BuildStudioMaterialSwatchTray(
                    swatches = swatches,
                    selectedSwatchId = swatches.firstOrNull()?.id,
                    channels = channels,
                    canPickFace = true,
                    applyEnabled = true,
                    onPickFace = { pickFaceClicks++ },
                    onSaveCurrentFace = { saveClicks++ },
                    onApplySwatch = { appliedSwatch = it },
                    onTogglePin = { pinnedId = it },
                    onRemoveSwatch = { removedId = it },
                    onClearUnpinned = { clearClicks++ },
                    onChannelsChange = { channels = it },
                )
            }
        }

        // Verify >= 48dp touch target heights on interactive controls
        composeRule.onNodeWithTag("build_swatch_pick_face").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_save_current").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_tile_0").assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_pin").assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_delete").assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_clear").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_chip_pbr").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_chip_diffuse").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Dispatch interactions
        composeRule.onNodeWithTag("build_swatch_pick_face").performClick()
        composeRule.onNodeWithTag("build_swatch_save_current").performClick()
        composeRule.onNodeWithTag("build_swatch_tile_0").performClick()
        composeRule.onNodeWithTag("build_swatch_pin").performClick()
        composeRule.onNodeWithTag("build_swatch_delete").performClick()
        composeRule.onNodeWithTag("build_swatch_clear").performClick()
        composeRule.onNodeWithTag("build_swatch_chip_pbr").performClick()

        composeRule.runOnIdle {
            assertEquals(1, pickFaceClicks)
            assertEquals(1, saveClicks)
            assertEquals(swatchA.id, appliedSwatch?.id)
            assertEquals(swatchA.id, pinnedId)
            assertEquals(swatchA.id, removedId)
            assertEquals(1, clearClicks)
            assertFalse(channels.pbrMaterial)
            assertTrue(channels.diffuse)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w320dp-h915dp-port")
    fun compactLargeTextSwatchActionsReflowAndChannelFocusScrollsIntoView() {
        val swatch = testSwatch("Brass", pinned = false, pbr = true)
        var channels by mutableStateOf(MaterialSwatchApplyChannels())
        var pickClicks = 0
        var saveClicks = 0
        var clearClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.M3_EXPRESSIVE) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                    Box(Modifier.width(320.dp)) {
                        BuildStudioMaterialSwatchTray(
                            swatches = listOf(swatch),
                            selectedSwatchId = swatch.id,
                            channels = channels,
                            canPickFace = true,
                            applyEnabled = true,
                            onPickFace = { pickClicks++ },
                            onSaveCurrentFace = { saveClicks++ },
                            onApplySwatch = {},
                            onTogglePin = {},
                            onRemoveSwatch = {},
                            onClearUnpinned = { clearClicks++ },
                            onChannelsChange = { channels = it },
                        )
                    }
                }
            }
        }

        val trayBounds = composeRule.onNodeWithTag("build_material_swatch_tray").getUnclippedBoundsInRoot()
        val actions = listOf(
            "build_swatch_pick_face",
            "build_swatch_save_current",
            "build_swatch_pin",
            "build_swatch_delete",
            "build_swatch_clear",
        )
        for (tag in actions) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("$tag left bound is within tray", bounds.left >= trayBounds.left - 1.dp)
            assertTrue("$tag right bound is within tray", bounds.right <= trayBounds.right + 1.dp)
        }

        val lastChannel = composeRule.onNodeWithTag("build_swatch_chip_uv_scale")
        val _ = lastChannel.requestFocus()
        composeRule.waitForIdle()
        val _ = lastChannel.assertIsFocused().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val strip = composeRule.onNodeWithTag("build_swatch_channel_strip").getUnclippedBoundsInRoot()
        val channelBounds = lastChannel.getUnclippedBoundsInRoot()
        assertTrue("Focused channel must scroll into strip", channelBounds.right <= strip.right + 1.dp)
        val previousUvSelection = channels.uvScale
        val _ = lastChannel.performClick()
        val _ = composeRule.onNodeWithTag("build_swatch_pick_face").performClick()
        val _ = composeRule.onNodeWithTag("build_swatch_save_current").performClick()
        val _ = composeRule.onNodeWithTag("build_swatch_clear").performClick()
        composeRule.runOnIdle {
            assertEquals(!previousUvSelection, channels.uvScale)
            assertEquals(1, pickClicks)
            assertEquals(1, saveClicks)
            assertEquals(1, clearClicks)
        }
    }

    @Test
    fun faceDropperBarDisplaysPromptAndCancelsOnCloseTap() {
        var cancelled = false
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                BuildStudioFaceDropperBar(onCancel = { cancelled = true })
            }
        }

        composeRule.onNodeWithTag("build_face_dropper_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("build_face_dropper_cancel")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()

        composeRule.runOnIdle {
            assertTrue(cancelled)
        }
    }
}
