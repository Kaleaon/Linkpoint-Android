package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
 * forward `enabled` under [LayoutPacks.SKEUOMORPH] in both standard and High-Contrast modes:
 * - [AxisNudgeRowChrome] & [AxisNudgeStackedChrome]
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

    private fun collectSubtreeBevels(tag: String): List<RoundedTactileBevelElement> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val _ = node.assertExists()
        val modifiers = mutableListOf<Modifier>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(node.fetchSemanticsNode().layoutInfo)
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
        return modifiers.filterIsInstance<RoundedTactileBevelElement>()
    }

    @Test
    fun buildStudioWrappersForwardEnabledToSkeuomorphBevelsInStandardAndHighContrastModes() {
        var highContrast by mutableStateOf(false)
        var controlsEnabled by mutableStateOf(false)
        val step = AxisStepOption(step = 0.1f, label = "0.1m")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SKEUOMORPH,
                highContrastOverride = highContrast,
            ) {
                Column(
                    modifier = Modifier
                        .width(360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Box(modifier = Modifier.testTag("wrap_nudge_row")) {
                        AxisNudgeRowChrome(
                            value = "1.0",
                            onValueChange = {},
                            label = "X",
                            stepOption = step,
                            decimals = 2,
                            valueRange = null,
                            nudgeTagPrefix = "nudge_row",
                            enabled = controlsEnabled,
                        ) { fieldModifier ->
                            Text("1.0", modifier = fieldModifier)
                        }
                    }

                    Box(modifier = Modifier.testTag("wrap_nudge_stacked")) {
                        AxisNudgeStackedChrome(
                            value = "2.0",
                            onValueChange = {},
                            label = "Y",
                            stepOption = step,
                            decimals = 2,
                            valueRange = null,
                            nudgeTagPrefix = "nudge_stacked",
                            enabled = controlsEnabled,
                        ) {
                            Text("2.0")
                        }
                    }

                    Box(modifier = Modifier.testTag("wrap_legacy_map")) {
                        BuildStudioLegacyMapCard(
                            title = "Normal Map",
                            tagPrefix = "test_normal",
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

                    Box(modifier = Modifier.testTag("wrap_repeats_per_meter")) {
                        BuildStudioRepeatsPerMeterRow(
                            tagPrefix = "test_rpm",
                            value = "1.00",
                            onValueChange = {},
                            errorMessage = null,
                            enabled = controlsEnabled,
                            helperText = null,
                            onApply = {},
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_legacy_uv")) {
                        BuildStudioLegacyUvCard(
                            title = "Normal UV",
                            tagPrefix = "test_uv",
                            enabled = controlsEnabled,
                            repU = "1.0",
                            repV = "1.0",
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

                    Box(modifier = Modifier.testTag("wrap_legacy_reflectance")) {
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

                    Box(modifier = Modifier.testTag("wrap_pbr_color")) {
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
                            testTagPrefix = "test_pbr_color",
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_pbr_texture_slot")) {
                        PbrTextureSlotRow(
                            slotName = "Base Color",
                            label = "Base Color Texture",
                            value = "",
                            onValueChange = {},
                            enabled = controlsEnabled,
                            worldInput = null,
                            assetDisplayNames = emptyMap(),
                            onBrowse = {},
                            onApply = {},
                            onClear = {},
                            testTagPrefix = "test_pbr_slot",
                        )
                    }
                }
            }
        }

        val wrapperTags = listOf(
            "wrap_nudge_row" to 2,
            "wrap_nudge_stacked" to 2,
            "wrap_legacy_map" to 1,
            "wrap_repeats_per_meter" to 1,
            "wrap_legacy_reflectance" to 1,
            "wrap_pbr_color" to 2,
            "wrap_pbr_texture_slot" to 1,
        )

        for (hc in listOf(false, true)) {
            composeRule.runOnUiThread {
                highContrast = hc
                controlsEnabled = false
            }
            composeRule.waitForIdle()

            val modeLabel = "SKEUOMORPH highContrast=$hc"
            for ((tag, minBevels) in wrapperTags) {
                val bevels = collectSubtreeBevels(tag)
                assertTrue(
                    "$modeLabel $tag must attach at least $minBevels RoundedTactileBevelElement(s) (got ${bevels.size})",
                    bevels.size >= minBevels,
                )
                assertTrue(
                    "$modeLabel disabled $tag bevels must all have enabled=false",
                    bevels.all { !it.enabled },
                )
            }
            // BuildStudioLegacyUvCard's outer card bevel dims while its nested accordion header stays interactive.
            val uvCardBevels = collectSubtreeBevels("test_uv_uv_card")
            assertTrue("$modeLabel test_uv_uv_card must attach a RoundedTactileBevelElement", uvCardBevels.isNotEmpty())
            assertTrue(
                "$modeLabel disabled BuildStudioLegacyUvCard outer bevel must have enabled=false",
                !uvCardBevels.first().enabled,
            )

            composeRule.runOnUiThread {
                controlsEnabled = true
            }
            composeRule.waitForIdle()

            for ((tag, _) in wrapperTags) {
                val bevels = collectSubtreeBevels(tag)
                assertTrue(
                    "$modeLabel enabled $tag must have enabled=true bevels",
                    bevels.any { it.enabled },
                )
            }
            val enabledUvCardBevels = collectSubtreeBevels("test_uv_uv_card")
            assertTrue(
                "$modeLabel enabled BuildStudioLegacyUvCard outer bevel must have enabled=true",
                enabledUvCardBevels.first().enabled,
            )
        }
    }
}
