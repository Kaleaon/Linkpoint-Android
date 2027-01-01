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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Compose Robolectric tests verifying that World Tools `ThemedSurface` wrappers
 * forward `enabled` to Skeuomorph bevels in both standard and High-Contrast modes:
 * - [MaterialSurfacePropertiesCard]
 * - [MaterialAlphaRenderingCard]
 * - [MaterialTexturesCard] (outer card + inner texture tiles)
 * - [MaterialUvTransformsCard] (outer card dims while expand/collapse remains interactive)
 * - [EepTexturePickerRow] (outer row + inner icon tile)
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
    fun worldToolsWrappersForwardEnabledAndPreserveLockedUvExpandCollapse() {
        var highContrast by mutableStateOf(false)
        var controlsEnabled by mutableStateOf(false)
        var uvExpanded by mutableStateOf(false)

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
                    Box(modifier = Modifier.testTag("wrap_mat_surface")) {
                        MaterialSurfacePropertiesCard(
                            draft = MaterialEditorDraft(),
                            enabled = controlsEnabled,
                            onDraftChange = {},
                            onPickBaseColor = {},
                            onPickEmissiveColor = {},
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_mat_alpha")) {
                        MaterialAlphaRenderingCard(
                            draft = MaterialEditorDraft(),
                            enabled = controlsEnabled,
                            onDraftChange = {},
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_mat_textures")) {
                        MaterialTexturesCard(
                            draft = MaterialEditorDraft(),
                            textureNames = emptyMap(),
                            enabled = controlsEnabled,
                            onBrowse = {},
                            onClear = {},
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_mat_uv")) {
                        MaterialUvTransformsCard(
                            draft = MaterialEditorDraft(),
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
                            activeSet = AoSet(name = "Test AO"),
                            runtime = AoRuntimeState(enabled = controlsEnabled),
                            onStep = {},
                        )
                    }
                }
            }
        }

        val strictAllDisabledTags = listOf(
            "wrap_mat_surface",
            "wrap_mat_alpha",
            "wrap_mat_textures",
            "wrap_mat_uv",
            "wrap_eep_texture_row",
            "wrap_ao_transport",
        )

        for (hc in listOf(false, true)) {
            val modeLabel = "SKEUOMORPH highContrast=$hc"

            composeRule.runOnUiThread {
                highContrast = hc
                controlsEnabled = false
                uvExpanded = false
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

            // EepTexturePickerRow must have both outer row + inner icon tile bevels disabled.
            val eepBevels = collectSubtreeBevels("wrap_eep_texture_row")
            assertTrue("$modeLabel EepTexturePickerRow must attach >= 2 bevels (got ${eepBevels.size})", eepBevels.size >= 2)

            // MaterialUvTransformsCard expand/collapse toggle must remain interactive while locked.
            assertFalse(uvExpanded)
            val _ = composeRule.onNodeWithTag("material_editor_uv_toggle").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertTrue("$modeLabel MaterialUvTransformsCard toggle must remain interactive when locked", uvExpanded)

            composeRule.runOnUiThread {
                controlsEnabled = true
            }
            composeRule.waitForIdle()

            for (tag in strictAllDisabledTags) {
                val bevels = collectSubtreeBevels(tag)
                assertTrue("$modeLabel enabled $tag must have enabled=true bevels", bevels.any { it.enabled })
            }
        }
    }
}
