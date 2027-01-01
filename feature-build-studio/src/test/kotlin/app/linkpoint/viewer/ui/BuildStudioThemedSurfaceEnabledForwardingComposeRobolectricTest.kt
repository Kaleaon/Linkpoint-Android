package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests verifying that Build Studio `ThemedSurface` wrappers
 * forward `enabled` to Skeuomorph bevels in both standard and High-Contrast modes:
 * - [ResponsiveAxisTripleRow] (`AxisNudgeRowChrome` at wide width and `AxisNudgeStackedChrome` at narrow width)
 * - [BuildStudioLegacyMapCard]
 * - [BuildStudioRepeatsPerMeterRow]
 * - [BuildStudioLegacyUvCard]
 * - [BuildStudioLegacyReflectanceCard]
 * - [PbrColorCard] (outer card + swatch preview)
 * - [PbrTextureSlotRow]
 */
@RunWith(RobolectricTestRunner::class)
class BuildStudioThemedSurfaceEnabledForwardingComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectSubtreeModifiers(rootLayoutInfo: LayoutInfo): List<Modifier> {
        val modifiers = mutableListOf<Modifier>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (info in current.getModifierInfo()) {
                modifiers.add(info.modifier)
            }
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.let { runCatching { it.invoke(current) as? List<*> }.getOrNull() }.orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return modifiers
    }

    private fun collectSubtreeBevels(tag: String): List<RoundedTactileBevelElement> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val _ = node.assertExists()
        return collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
            .filterIsInstance<RoundedTactileBevelElement>()
    }

    @Test
    fun buildStudioWrappersForwardEnabledToSkeuomorphBevels() {
        var highContrast by mutableStateOf(false)
        var controlsEnabled by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SKEUOMORPH,
                highContrastOverride = highContrast,
            ) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Box(modifier = Modifier.width(640.dp).testTag("wrap_axis_row_wide")) {
                        ResponsiveAxisTripleRow(
                            firstValue = "1.0",
                            onFirstChange = {},
                            firstLabel = "X",
                            secondValue = "2.0",
                            onSecondChange = {},
                            secondLabel = "Y",
                            thirdValue = "3.0",
                            onThirdChange = {},
                            thirdLabel = "Z",
                            stepTagPrefix = "pos_wide",
                            enabled = controlsEnabled,
                        )
                    }

                    Box(modifier = Modifier.width(240.dp).testTag("wrap_axis_row_stacked")) {
                        ResponsiveAxisTripleRow(
                            firstValue = "1.0",
                            onFirstChange = {},
                            firstLabel = "X",
                            secondValue = "2.0",
                            onSecondChange = {},
                            secondLabel = "Y",
                            thirdValue = "3.0",
                            onThirdChange = {},
                            thirdLabel = "Z",
                            stepTagPrefix = "pos_stacked",
                            enabled = controlsEnabled,
                        )
                    }

                    Box(modifier = Modifier.width(360.dp).testTag("wrap_legacy_map_card")) {
                        BuildStudioLegacyMapCard(
                            title = "Normal Map",
                            tagPrefix = "normal",
                            enabled = controlsEnabled,
                            supportsInventoryBrowse = true,
                            uuidStr = "",
                            pickedAssetName = null,
                            assetDisplayNames = emptyMap(),
                            showManualUuid = false,
                            uuidError = null,
                            onToggleManualUuid = {},
                            onManualUuidChange = {},
                            onBrowseInventory = {},
                            onClear = {},
                        )
                    }

                    Box(modifier = Modifier.width(360.dp).testTag("wrap_repeats_per_meter")) {
                        BuildStudioRepeatsPerMeterRow(
                            tagPrefix = "diffuse",
                            value = "1.00",
                            onValueChange = {},
                            errorMessage = null,
                            enabled = controlsEnabled,
                            helperText = null,
                            onApply = {},
                        )
                    }

                    Box(modifier = Modifier.width(360.dp).testTag("wrap_legacy_uv_card")) {
                        BuildStudioLegacyUvCard(
                            title = "Normal UV",
                            tagPrefix = "normal_uv",
                            enabled = controlsEnabled,
                            repU = "1.00",
                            repV = "1.00",
                            repUError = null,
                            repVError = null,
                            offU = 0f,
                            offV = 0f,
                            rotDeg = 0f,
                            onRepUChange = {},
                            onRepVChange = {},
                            onOffUChange = {},
                            onOffVChange = {},
                            onRotDegChange = {},
                            onSyncWithDiffuse = {},
                        )
                    }

                    Box(modifier = Modifier.width(360.dp).testTag("wrap_legacy_reflectance")) {
                        BuildStudioLegacyReflectanceCard(
                            glossiness = 51,
                            environmentIntensity = 0,
                            specR = 1f,
                            specG = 1f,
                            specB = 1f,
                            enabled = controlsEnabled,
                            colorSampler = null,
                            onGlossinessChange = {},
                            onEnvironmentChange = {},
                            onSpecRChange = {},
                            onSpecGChange = {},
                            onSpecBChange = {},
                        )
                    }

                    Box(modifier = Modifier.width(360.dp).testTag("wrap_pbr_color_card")) {
                        PbrColorCard(
                            title = "Base Color",
                            r = 0.5f,
                            g = 0.6f,
                            b = 0.7f,
                            enabled = controlsEnabled,
                            onRChange = {},
                            onGChange = {},
                            onBChange = {},
                            onCommit = {},
                            testTagPrefix = "pbr_base_color",
                        )
                    }

                    Box(modifier = Modifier.width(360.dp).testTag("wrap_pbr_texture_slot")) {
                        PbrTextureSlotRow(
                            slotName = "Base Color",
                            label = "Base Color",
                            value = "",
                            onValueChange = {},
                            enabled = controlsEnabled,
                            worldInput = null,
                            assetDisplayNames = emptyMap(),
                            onBrowse = {},
                            onApply = {},
                            onClear = {},
                            testTagPrefix = "pbr_tex_base",
                        )
                    }
                }
            }
        }

        val strictAllDisabledTags = listOf(
            "wrap_axis_row_wide",
            "wrap_axis_row_stacked",
            "wrap_legacy_map_card",
            "wrap_repeats_per_meter",
            "wrap_legacy_reflectance",
            "wrap_pbr_color_card",
            "wrap_pbr_texture_slot",
        )

        for (hc in listOf(false, true)) {
            val modeLabel = "SKEUOMORPH highContrast=$hc"

            composeRule.runOnUiThread {
                highContrast = hc
                controlsEnabled = false
            }
            composeRule.waitForIdle()

            for (tag in strictAllDisabledTags) {
                val bevels = collectSubtreeBevels(tag)
                assertTrue("$modeLabel $tag must attach RoundedTactileBevelElement", bevels.isNotEmpty())
                assertTrue(
                    "$modeLabel disabled $tag bevels must all have enabled=false (got ${bevels.count { it.enabled }} enabled of ${bevels.size})",
                    bevels.all { !it.enabled },
                )
            }

            // BuildStudioLegacyUvCard's outer card bevel (first in BFS order) must be disabled,
            // while nested always-interactive accordion headers remain enabled.
            val uvCardBevels = collectSubtreeBevels("normal_uv_uv_card")
            assertTrue("$modeLabel normal_uv_uv_card must attach RoundedTactileBevelElement", uvCardBevels.isNotEmpty())
            assertTrue(
                "$modeLabel disabled BuildStudioLegacyUvCard outer card bevel must have enabled=false",
                !uvCardBevels.first().enabled,
            )

            composeRule.runOnUiThread {
                controlsEnabled = true
            }
            composeRule.waitForIdle()

            for (tag in strictAllDisabledTags) {
                val bevels = collectSubtreeBevels(tag)
                assertTrue("$modeLabel enabled $tag must have enabled=true bevels", bevels.any { it.enabled })
            }
            val enabledUvCardBevels = collectSubtreeBevels("normal_uv_uv_card")
            assertTrue(
                "$modeLabel enabled BuildStudioLegacyUvCard outer card bevel must have enabled=true",
                enabledUvCardBevels.first().enabled,
            )
        }
    }
}
