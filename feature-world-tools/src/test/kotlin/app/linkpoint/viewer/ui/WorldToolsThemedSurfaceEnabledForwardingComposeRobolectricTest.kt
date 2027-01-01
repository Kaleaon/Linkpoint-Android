package app.linkpoint.viewer.ui

import android.app.Application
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
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.AoRuntimeState
import app.linkpoint.core.tools.AoSet
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Compose Robolectric tests verifying that `feature-world-tools` `ThemedSurface`
 * wrappers forward `enabled` under [LayoutPacks.SKEUOMORPH] in both standard and High-Contrast
 * modes:
 * - [MaterialSurfacePropertiesCard]
 * - [MaterialAlphaRenderingCard]
 * - [MaterialTexturesCard] (outer card + inner texture tiles)
 * - [MaterialUvTransformsCard] (preserving expand/collapse interactivity when disabled)
 * - [EepTexturePickerRow] (outer row + icon tile)
 * - [AoTransportBar]
 */
@RunWith(RobolectricTestRunner::class)
class WorldToolsThemedSurfaceEnabledForwardingComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.material_editor_alpha_rendering
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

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
    fun worldToolsWrappersForwardEnabledAndUvCardRemainsExpandableWhenDisabled() {
        var highContrast by mutableStateOf(false)
        var controlsEnabled by mutableStateOf(false)
        var uvExpanded by mutableStateOf(false)
        val draft = MaterialEditorDraft()
        val aoSet = AoSet(name = "Default AO")
        val aoRuntime = AoRuntimeState(enabled = false)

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
                    Box(modifier = Modifier.testTag("wrap_material_surface")) {
                        MaterialSurfacePropertiesCard(
                            draft = draft,
                            enabled = controlsEnabled,
                            onDraftChange = {},
                            onPickBaseColor = {},
                            onPickEmissiveColor = {},
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_material_alpha")) {
                        MaterialAlphaRenderingCard(
                            draft = draft,
                            enabled = controlsEnabled,
                            onDraftChange = {},
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_material_textures")) {
                        MaterialTexturesCard(
                            draft = draft,
                            textureNames = emptyMap(),
                            enabled = controlsEnabled,
                            onBrowse = {},
                            onClear = {},
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_material_uv")) {
                        MaterialUvTransformsCard(
                            draft = draft,
                            expanded = uvExpanded,
                            onToggleExpanded = { uvExpanded = !uvExpanded },
                            selectedSlot = MaterialEditorTextureSlot.BASE_COLOR,
                            onSelectSlot = {},
                            enabled = controlsEnabled,
                            onDraftChange = {},
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_eep_texture_row")) {
                        EepTexturePickerRow(
                            slotLabel = "Sun Texture",
                            currentLabel = "Default",
                            icon = LinkpointIcons.Inventory.Texture,
                            tagPrefix = "eep_sun_tex",
                            enabled = controlsEnabled,
                            onPick = {},
                            onReset = {},
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_ao_transport")) {
                        AoTransportBar(
                            enabled = controlsEnabled,
                            activeSet = aoSet,
                            runtime = aoRuntime,
                            onStep = {},
                        )
                    }
                }
            }
        }

        val wrapperTags = listOf(
            "wrap_material_surface" to 1,
            "wrap_material_alpha" to 1,
            "wrap_material_textures" to 2,
            "wrap_material_uv" to 1,
            "wrap_eep_texture_row" to 2,
            "wrap_ao_transport" to 1,
        )

        for (hc in listOf(false, true)) {
            composeRule.runOnUiThread {
                highContrast = hc
                controlsEnabled = false
                uvExpanded = false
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

            // MaterialUvTransformsCard expand/collapse toggle must stay interactive when editing is locked.
            val _ = composeRule.onNodeWithTag("material_editor_uv_toggle").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertTrue("$modeLabel MaterialUvTransformsCard toggle must still expand when enabled=false", uvExpanded)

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
        }
    }
}
