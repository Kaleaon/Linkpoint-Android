package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.WearableTextureSlotSpec
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Offline Compose Robolectric tests verifying that picker dialogs with flexible weighted
 * `LazyColumn` bounds keep sibling controls visible and unclipped on compact landscape
 * (`640.dp x 360.dp`) viewports and `2.0x` font scale.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PickerDialogViewportComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun localTexturePickerSheetKeepsCloseVisibleOnCompactLandscape() {
        verifyLocalTexturePickerSheetViewport(fontScale = 1.0f)
    }

    @Test
    fun localTexturePickerSheetKeepsCloseVisibleAt200PercentFontScale() {
        verifyLocalTexturePickerSheetViewport(fontScale = 2.0f)
    }

    @Test
    fun localTexturePickerSheetHandlesImportingProgressOnCompactLandscape200PercentFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val pngBytes = LocalTextureBitmapHelper.encodeBitmapToPngBytes(
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888),
        )
        repeat(8) { idx ->
            val _ = host.session.localTextures.register(
                displayName = "Texture $idx",
                width = 16,
                height = 16,
                rgbaBottomUp = ByteArray(16 * 16 * 4) { 0x55 },
                hasAlpha = false,
                pngBytes = pngBytes,
            )
        }
        try {
            withCompactLandscapeViewport(fontScale = 2.0f) {
                composeRule.mainClock.autoAdvance = false
                try {
                    composeRule.setContent {
                        val baseDensity = LocalDensity.current
                        CompositionLocalProvider(
                            LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                        ) {
                            LinkpointTheme(palette = Palettes.ALL.first()) {
                                LocalTexturePickerSheet(
                                    host = host,
                                    onApplyLocalTexture = { false },
                                    onPromoteToUpload = {},
                                    onDismiss = {},
                                    initialImporting = true,
                                )
                            }
                        }
                    }
                    composeRule.mainClock.advanceTimeBy(100L)

                    assertVisibleAndUnclipped(
                        node = composeRule.onNodeWithTag("local_texture_picker_close"),
                        label = "local_texture_picker_close",
                        maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
                    )
                    assertVisibleAndUnclipped(
                        node = composeRule.onNodeWithTag("local_texture_import_progress"),
                        label = "local_texture_import_progress",
                        maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
                    )
                } finally {
                    composeRule.mainClock.autoAdvance = true
                }
            }
        } finally {
            host.clearAllLocalTextures()
        }
    }

    @Test
    fun localTexturePickerSheetHandlesUndoBannerOnCompactLandscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val pngBytes = LocalTextureBitmapHelper.encodeBitmapToPngBytes(
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888),
        )
        repeat(8) { idx ->
            val _ = host.session.localTextures.register(
                displayName = "Banner Tex $idx",
                width = 16,
                height = 16,
                rgbaBottomUp = ByteArray(16 * 16 * 4) { 0x55 },
                hasAlpha = false,
                pngBytes = pngBytes,
            )
        }
        try {
            withCompactLandscapeViewport(fontScale = 1.0f) {
                composeRule.setContent {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LocalTexturePickerSheet(
                            host = host,
                            onApplyLocalTexture = { false },
                            onPromoteToUpload = {},
                            onDismiss = {},
                            undoTimeoutMs = 5_000L,
                        )
                    }
                }
                composeRule.waitForIdle()

                // Trigger apply failure error, then undo banner via remove; verify tight height bounds do not throw and close stays visible.
                val _ = composeRule.onAllNodesWithTag("local_texture_apply_btn")[0]
                    .performSemanticsAction(SemanticsActions.OnClick)
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("local_texture_picker_error").assertExists()

                val _ = composeRule.onAllNodesWithTag("local_texture_remove_btn")[0]
                    .performSemanticsAction(SemanticsActions.OnClick)
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("local_texture_undo_banner").assertExists()
                assertVisibleAndUnclipped(
                    node = composeRule.onNodeWithTag("local_texture_picker_close"),
                    label = "local_texture_picker_close",
                    maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
                )
            }
        } finally {
            host.clearAllLocalTextures()
        }
    }

    @Test
    fun localTexturePickerSheetEmptyStateDoesNotReserveListSpace() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.clearAllLocalTextures()
        withCompactLandscapeViewport(fontScale = 1.0f) {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LocalTexturePickerSheet(
                        host = host,
                        onApplyLocalTexture = { true },
                        onPromoteToUpload = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            assertVisibleAndUnclipped(
                node = composeRule.onNodeWithTag("local_texture_picker_empty"),
                label = "local_texture_picker_empty",
                maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
            )
            assertVisibleAndUnclipped(
                node = composeRule.onNodeWithTag("local_texture_picker_close"),
                label = "local_texture_picker_close",
                maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
            )
            val sheetBounds = composeRule.onNodeWithTag("local_texture_picker_sheet").getBoundsInRoot()
            assertTrue(
                "Empty LocalTexturePickerSheet body (${sheetBounds.height}) should stay compact without reserving 380dp list height",
                sheetBounds.height < 300.dp,
            )
        }
    }

    @Test
    fun attachmentPointPickerDialogKeepsModeChipsVisibleOnCompactLandscape() {
        verifyAttachmentPointPickerViewport(fontScale = 1.0f)
    }

    @Test
    fun attachmentPointPickerDialogKeepsModeChipsVisibleAt200PercentFontScale() {
        verifyAttachmentPointPickerViewport(fontScale = 2.0f)
    }

    @Test
    fun appearanceTexturePickerDialogKeepsUuidInputVisibleOnCompactLandscape() {
        verifyAppearanceTexturePickerViewport(fontScale = 1.0f)
    }

    @Test
    fun appearanceTexturePickerDialogKeepsUuidInputVisibleAt200PercentFontScale() {
        verifyAppearanceTexturePickerViewport(fontScale = 2.0f)
    }

    @Test
    fun appearanceTexturePickerDialogEmptyStateKeepsUuidInputVisible() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val emptyText = app.getString(R.string.settings_outfits_appearance_no_inventory_textures)
        withCompactLandscapeViewport(fontScale = 2.0f) {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        AppearanceTexturePickerDialog(
                            host = app.host,
                            activeTextureSlot = TEST_TEXTURE_SLOT,
                            canEditTextures = true,
                            manualTextureUuid = "",
                            onManualTextureUuidChange = {},
                            inventoryTextures = emptyList(),
                            onApplyTexture = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            assertVisibleAndUnclipped(
                node = composeRule.onNodeWithText(emptyText),
                label = "empty_inventory_textures_text",
                maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
            )
            composeRule.onNodeWithTag("appearance_texture_uuid_input").assertDoesNotExist()
            val manualToggle = composeRule.onNodeWithTag("appearance_texture_manual_uuid_toggle")
            assertVisibleAndUnclipped(
                node = manualToggle,
                label = "appearance_texture_manual_uuid_toggle",
                maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
            )
            val _ = manualToggle.performClick()
            composeRule.waitForIdle()
            val uuidNode = composeRule.onNodeWithTag("appearance_texture_uuid_input")
            val _ = uuidNode.performScrollTo()
            composeRule.waitForIdle()
            assertVisibleAndUnclipped(
                node = uuidNode,
                label = "appearance_texture_uuid_input",
                maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
            )
        }
    }

    private fun verifyLocalTexturePickerSheetViewport(fontScale: Float) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val pngBytes = LocalTextureBitmapHelper.encodeBitmapToPngBytes(
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888),
        )
        repeat(10) { idx ->
            val _ = host.session.localTextures.register(
                displayName = "Local Tex $idx",
                width = 16,
                height = 16,
                rgbaBottomUp = ByteArray(16 * 16 * 4) { 0x66 },
                hasAlpha = false,
                pngBytes = pngBytes,
            )
        }
        var dismissed = false
        try {
            withCompactLandscapeViewport(fontScale = fontScale) {
                composeRule.setContent {
                    val baseDensity = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                    ) {
                        LinkpointTheme(palette = Palettes.ALL.first()) {
                            LocalTexturePickerSheet(
                                host = host,
                                onApplyLocalTexture = { true },
                                onPromoteToUpload = {},
                                onDismiss = { dismissed = true },
                            )
                        }
                    }
                }
                composeRule.waitForIdle()

                val closeNode = composeRule.onNodeWithTag("local_texture_picker_close")
                assertVisibleAndUnclipped(
                    node = closeNode,
                    label = "local_texture_picker_close (fontScale=$fontScale)",
                    maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
                )
                val _ = closeNode.assertHeightIsAtLeast(48.dp)
                val _ = closeNode.performClick()
                composeRule.waitForIdle()
                assertTrue("Expected local_texture_picker_close click to dismiss", dismissed)
            }
        } finally {
            host.clearAllLocalTextures()
        }
    }

    private fun verifyAttachmentPointPickerViewport(fontScale: Float) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val cancelLabel = app.getString(FeatureWorldToolsR.string.settings_cache_settings_cancel)
        var dismissed = false
        withCompactLandscapeViewport(fontScale = fontScale) {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        AttachmentPointPickerDialog(
                            itemName = "Cyber Visor",
                            onDismiss = { dismissed = true },
                            onSelect = { _, _, _ -> },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val addChip = composeRule.onNodeWithTag("attach_picker_mode_add")
            val replaceChip = composeRule.onNodeWithTag("attach_picker_mode_replace")
            val cancelButton = composeRule.onNodeWithText(cancelLabel)

            assertVisibleAndUnclipped(
                node = addChip,
                label = "attach_picker_mode_add (fontScale=$fontScale)",
                maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
            )
            assertVisibleAndUnclipped(
                node = replaceChip,
                label = "attach_picker_mode_replace (fontScale=$fontScale)",
                maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
            )
            assertVisibleAndUnclipped(
                node = cancelButton,
                label = "attach_picker_cancel (fontScale=$fontScale)",
                maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
            )
            val _ = replaceChip.performClick()
            composeRule.waitForIdle()
            val _ = cancelButton.performClick()
            composeRule.waitForIdle()
            assertTrue("Expected cancel click to dismiss AttachmentPointPickerDialog", dismissed)
        }
    }

    private fun verifyAppearanceTexturePickerViewport(fontScale: Float) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parentId = UUID.randomUUID()
        val textures = List(12) { idx ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = parentId,
                name = "Inventory Texture $idx",
                assetType = 0,
                invType = 0,
                description = "",
                assetId = UUID.randomUUID(),
            )
        }
        withCompactLandscapeViewport(fontScale = fontScale) {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        AppearanceTexturePickerDialog(
                            host = app.host,
                            activeTextureSlot = TEST_TEXTURE_SLOT,
                            canEditTextures = true,
                            manualTextureUuid = "",
                            onManualTextureUuidChange = {},
                            inventoryTextures = textures,
                            onApplyTexture = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("appearance_texture_uuid_input").assertDoesNotExist()
            // Inventory rows must not display raw 8-character UUID prefixes.
            composeRule.onNodeWithText(textures.first().assetId.toString().take(8)).assertDoesNotExist()
            val manualToggle = composeRule.onNodeWithTag("appearance_texture_manual_uuid_toggle")
            assertVisibleAndUnclipped(
                node = manualToggle,
                label = "appearance_texture_manual_uuid_toggle (fontScale=$fontScale)",
                maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
            )
            val _ = manualToggle.performClick()
            composeRule.waitForIdle()
            val uuidNode = composeRule.onNodeWithTag("appearance_texture_uuid_input")
            val _ = uuidNode.performScrollTo()
            composeRule.waitForIdle()
            assertVisibleAndUnclipped(
                node = uuidNode,
                label = "appearance_texture_uuid_input (fontScale=$fontScale)",
                maxViewportHeight = COMPACT_LANDSCAPE_HEIGHT,
            )
        }
    }

    private fun withCompactLandscapeViewport(fontScale: Float, block: () -> Unit) {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land")
        RuntimeEnvironment.setFontScale(fontScale)
        try {
            block()
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
            RuntimeEnvironment.setQualifiers("w411dp-h891dp")
        }
    }

    private fun assertVisibleAndUnclipped(
        node: SemanticsNodeInteraction,
        label: String,
        maxViewportHeight: Dp,
    ) {
        val _ = node.assertIsDisplayed()
        val bounds = node.getBoundsInRoot()
        val unclipped = node.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected $label to have positive height, got ${bounds.height}",
            bounds.height > 0.dp,
        )
        assertTrue(
            "Expected $label not to be clipped vertically (bounds=${bounds.height}, unclipped=${unclipped.height})",
            bounds.height >= unclipped.height - 1.dp,
        )
        assertTrue(
            "Expected $label top (${bounds.top}) >= 0dp",
            bounds.top >= (-1).dp,
        )
        assertTrue(
            "Expected $label bottom (${bounds.bottom}) <= viewport height ($maxViewportHeight)",
            bounds.bottom <= maxViewportHeight + 1.dp,
        )
    }

    private companion object {
        val COMPACT_LANDSCAPE_HEIGHT = 360.dp
        val TEST_TEXTURE_SLOT = WearableTextureSlotSpec(
            teIndex = 8,
            wearableType = WearableType.SHIRT,
            label = "Upper Fabric",
        )
    }
}
