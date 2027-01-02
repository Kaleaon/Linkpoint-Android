package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose UI tests verifying that Sound Studio DSP chips,
 * Avatar Health Crowd Diet preset chips, Material Editor Flip H/V chips, and EEP Editor
 * footer buttons reflow cleanly without text clipping, ellipsis, or overlap at 200% font scale
 * on a 360dp viewport while preserving 48dp minimum touch targets and existing testTags.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp")
class FontScaleWorldToolsReflowComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.alt_monitor_accept
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun tearDown() {
        createdHosts.forEach { it.close() }
        createdHosts.clear()
    }

    private fun createHost(): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        return ViewerHost(app).also { createdHosts += it }
    }

    private fun collectTextLayouts(
        node: SemanticsNode,
        out: MutableList<TextLayoutResult> = mutableListOf(),
    ): List<TextLayoutResult> {
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        if (action != null) {
            val results = mutableListOf<TextLayoutResult>()
            if (action(results)) {
                out.addAll(results)
            }
        }
        for (child in node.children) {
            val _ = collectTextLayouts(child, out)
        }
        return out
    }

    private fun assertReadableNonEllipsizedControl(tag: String, scrollFirst: Boolean = true): DpRect {
        val node = composeRule.onNodeWithTag(tag)
        if (scrollFirst) {
            val _ = node.performScrollTo()
        }
        val _ = node
            .assertIsDisplayed()
            .assertHeightIsAtLeast(AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)

        val semanticsNode = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = collectTextLayouts(semanticsNode)
        assertTrue("Expected text layout inside $tag", layouts.isNotEmpty())
        for (layout in layouts) {
            val text = layout.layoutInput.text.text
            assertFalse("Expected zero didOverflowHeight for '$text' in $tag", layout.didOverflowHeight)
            for (line in 0 until layout.lineCount) {
                assertFalse(
                    "Expected line $line of '$text' in $tag not to be ellipsized",
                    layout.isLineEllipsized(line),
                )
                assertFalse(
                    "Expected line $line of '$text' in $tag not to clip horizontally (lineRight=${layout.getLineRight(line)}, width=${layout.size.width})",
                    layout.getLineRight(line) > layout.size.width.toFloat() + 0.5f,
                )
            }
        }
        return node.getUnclippedBoundsInRoot()
    }

    private fun assertNoOverlap(boundsByTag: Map<String, DpRect>, tolerance: Dp = 1.dp) {
        val entries = boundsByTag.entries.toList()
        for (i in entries.indices) {
            for (j in i + 1 until entries.size) {
                val (tagA, a) = entries[i]
                val (tagB, b) = entries[j]
                val horizontalOverlap = a.left < b.right - tolerance && b.left < a.right - tolerance
                val verticalOverlap = a.top < b.bottom - tolerance && b.top < a.bottom - tolerance
                assertFalse(
                    "Controls '$tagA' ($a) and '$tagB' ($b) overlap at 200% font scale",
                    horizontalOverlap && verticalOverlap,
                )
            }
        }
    }

    @Test
    fun soundStudioDspChipsReflowIntoMultipleRowsWithoutClippingAt200PercentFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.width(360.dp)) {
                        SoundStudioDspChipsRow(
                            fadeInEnabled = true,
                            fadeOutEnabled = false,
                            normalizeEnabled = true,
                            enabled = true,
                            onToggleFadeIn = {},
                            onToggleFadeOut = {},
                            onToggleNormalize = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val tags = listOf(
            "mic_studio_fade_in_chip",
            "mic_studio_fade_out_chip",
            "mic_studio_normalize_chip",
        )
        val bounds = tags.associateWith { assertReadableNonEllipsizedControl(it, scrollFirst = false) }
        assertNoOverlap(bounds)
        val distinctRows = bounds.values.map { it.top.value.toInt() / 16 }.distinct()
        assertTrue(
            "Expected SoundStudioDspChipsRow to wrap onto multiple rows at 200% font scale on 360dp viewport, bounds=$bounds",
            distinctRows.size >= 2,
        )
    }

    @Test
    fun avatarHealthCrowdDietPresetChipsReflowWithoutClippingAt200PercentFontScale() {
        val host = createHost()
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.width(360.dp)) {
                        AvatarHealthSheet(
                            host = host,
                            onResetSkeleton = {},
                            onClose = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val tags = listOf(
            "avatar_health_crowd_diet_preset_arc",
            "avatar_health_crowd_diet_preset_scripts",
        )
        tags.forEach { assertReadableNonEllipsizedControl(it) }
        val bounds = tags.associateWith { composeRule.onNodeWithTag(it).getUnclippedBoundsInRoot() }
        assertNoOverlap(bounds)
    }

    @Test
    fun materialEditorFlipChipsReflowWithoutClippingAt200PercentFontScale() {
        val materialItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000057"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000057"),
            name = "Brushed Brass",
            assetType = 57,
            invType = 26,
            description = "Metallic PBR material",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000057"),
            baseMask = InventoryItem.PERM_ALL,
            ownerMask = InventoryItem.PERM_ALL,
        )
        var draft by mutableStateOf(MaterialEditorDraft())

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.width(360.dp)) {
                        MaterialEditorContent(
                            mode = MaterialEditMode.Edit(materialItem),
                            materialName = materialItem.name,
                            onMaterialNameChange = {},
                            draft = draft,
                            baselineDraft = draft,
                            onDraftChange = { draft = it },
                            readOnlyReason = null,
                            canSaveAs = true,
                            loading = false,
                            loadError = null,
                            onRetryLoad = {},
                            saving = false,
                            saveError = null,
                            textureNames = emptyMap(),
                            onBrowseTexture = {},
                            onSave = {},
                            onSaveAs = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("material_editor_uv_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val tags = listOf(
            "material_editor_uv_flip_h",
            "material_editor_uv_flip_v",
        )
        tags.forEach { assertReadableNonEllipsizedControl(it) }
        val bounds = tags.associateWith { composeRule.onNodeWithTag(it).getUnclippedBoundsInRoot() }
        assertNoOverlap(bounds)
    }

    @Test
    fun eepEditorFooterButtonsRenderReadableLabelsWithoutOverlapAt200PercentFontScale() {
        val host = createHost()
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(
                        modifier = Modifier
                            .width(360.dp)
                            .height(640.dp),
                    ) {
                        EepEditorDialog(
                            host = host,
                            onDismiss = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val tags = listOf(
            "eep_apply_primary",
            "eep_open_save_dialog_button",
        )
        tags.forEach { assertReadableNonEllipsizedControl(it) }
        val bounds = tags.associateWith { composeRule.onNodeWithTag(it).getUnclippedBoundsInRoot() }
        assertNoOverlap(bounds)
    }
}
