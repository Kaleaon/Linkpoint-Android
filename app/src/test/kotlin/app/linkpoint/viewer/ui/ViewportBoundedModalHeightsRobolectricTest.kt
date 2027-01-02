package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SnapshotJournalStore
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.world.SavedMediaStoreSnapshot
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.util.UUID

/**
 * Compact landscape (`w640dp-h360dp-land`), simulated IME, and 2.0x font-scale Robolectric
 * regression suite verifying viewport-bounded preview and editor heights across
 * [WorldMapPhotoMemorySheet], [InventoryTexturePreviewDialog], and [NotecardEditorDialog].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewportBoundedModalHeightsRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    private fun dispatchImeInsets(view: View, imeBottomPx: Int) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Composable
    private fun ModalTestHost(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float = 1.0f,
        onRootView: (View) -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalReduceMotionPreference provides true,
            LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
        ) {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val view = LocalView.current
                onRootView(view)
                Box(modifier = Modifier.size(width = widthDp.dp, height = heightDp.dp)) {
                    content()
                }
            }
        }
    }

    private fun sampleTextureData(): TextureData {
        val rgba = byteArrayOf(
            0, 255.toByte(), 0, 255.toByte(), 0, 0, 255.toByte(), 128.toByte(),
            255.toByte(), 0, 0, 255.toByte(), 255.toByte(), 255.toByte(), 255.toByte(), 64,
        )
        return TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(rgba),
            isTopDown = false,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun worldMapPhotoMemorySheet_compactLandscape_clampsThumbnailAndKeepsMetadataAndActionsReachable() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = SnapshotJournalStore(app.filesDir.resolve("test_compact_photo_memory"))
        val _ = store.clearAllGrids()
        val scope = "agni_compact_photo_memory"
        val entryA = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("snap_a.jpg", Uri.parse("content://media/external/images/media/901")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 140,
                y = 90,
                z = 26,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            ),
            thumbnailWebpBytes = null,
        )
        val entryB = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("snap_b.jpg", Uri.parse("content://media/external/images/media/902")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 142,
                y = 92,
                z = 26,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_003_600_000L),
            ),
            thumbnailWebpBytes = null,
        )
        val pin = WorldMapPhotoMemoryLogic.groupByRegion(listOf(entryA, entryB)).single()

        try {
            composeRule.setContent {
                ModalTestHost(widthDp = 640, heightDp = 360) {
                    WorldMapPhotoMemorySheet(
                        pin = pin,
                        accountScope = scope,
                        journalStore = store,
                        onTeleport = {},
                        onCopySlurl = {},
                        onRemoveEntry = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val previewBounds = composeRule.onNodeWithTag("world_map_photo_memory_preview_box")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected compact landscape thumbnail height to stay below usable sheet height (< 200.dp), got ${previewBounds.height}",
                previewBounds.height > 0.dp && previewBounds.height < 200.dp,
            )

            val _ = composeRule.onNodeWithTag("world_map_photo_memory_date")
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("world_map_photo_memory_teleport")
                .performScrollTo()
                .assertIsDisplayed()
        } finally {
            val _ = store.clearAllGrids()
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun inventoryTexturePreviewDialog_compactLandscape_clampsPreviewAndKeepsZoomControlsReachable() {
        val host = createHost("compact_landscape_texture_preview")
        val item = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000001001"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000001002"),
            name = "Compact Landscape Texture",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = UUID.fromString("00000000-0000-4000-8000-000000001003"),
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )

        composeRule.setContent {
            ModalTestHost(widthDp = 640, heightDp = 360) {
                InventoryTexturePreviewDialog(
                    host = host,
                    item = item,
                    onDismiss = {},
                    loadTexture = { sampleTextureData() },
                    decodeDispatcher = Dispatchers.Main.immediate,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasTestTag("texture_preview_zoom_1x"))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        val surfaceBounds = composeRule.onNodeWithTag("texture_preview_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected compact landscape texture preview surface to stay clamped inside dialog body (< 168.dp), got ${surfaceBounds.height}",
            surfaceBounds.height > 0.dp && surfaceBounds.height < 168.dp,
        )

        val _ = composeRule.onNodeWithTag("texture_preview_zoom_1x")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("texture_preview_checkerboard_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun notecardEditorDialog_compactLandscape_keepsBodyInputAndSizeCounterVisible() {
        val host = createHost("compact_landscape_notecard_editor")
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000002001")

        composeRule.setContent {
            ModalTestHost(widthDp = 640, heightDp = 360) {
                NotecardEditorDialog(
                    host = host,
                    mode = NotecardEditMode.Create(folderId = folderId),
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val bodyBounds = composeRule.onNodeWithTag("notecard_editor_body_input")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected compact landscape notecard body input to clamp below 7-line portrait floor (< 170.dp), got ${bodyBounds.height}",
            bodyBounds.height > 0.dp && bodyBounds.height < 170.dp,
        )
        val _ = composeRule.onNodeWithTag("notecard_editor_size_counter")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun notecardEditorDialog_portraitWithSimulatedIme_shrinksBodyFieldAndKeepsCounterVisible() {
        val host = createHost("portrait_ime_notecard_editor")
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000002002")
        var rootView: View? = null

        composeRule.setContent {
            ModalTestHost(widthDp = 360, heightDp = 640, onRootView = { rootView = it }) {
                NotecardEditorDialog(
                    host = host,
                    mode = NotecardEditMode.Create(folderId = folderId),
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val standardHeight = composeRule.onNodeWithTag("notecard_editor_body_input")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .height

        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, imeBottomPx = 280) }
        }
        composeRule.waitForIdle()

        val imeHeight = composeRule.onNodeWithTag("notecard_editor_body_input")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Expected simulated 280dp IME to shrink notecard body input below standard portrait height ($standardHeight), got $imeHeight",
            imeHeight > 0.dp && imeHeight < standardHeight,
        )
        val _ = composeRule.onNodeWithTag("notecard_editor_size_counter")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun notecardEditorDialog_doubleFontScale_keepsBodyInputAndSizeCounterVisible() {
        val host = createHost("large_font_notecard_editor")
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000002003")

        composeRule.setContent {
            ModalTestHost(widthDp = 360, heightDp = 640, fontScale = 2.0f) {
                NotecardEditorDialog(
                    host = host,
                    mode = NotecardEditMode.Create(folderId = folderId),
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val bodyBounds = composeRule.onNodeWithTag("notecard_editor_body_input")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 2.0x font-scale notecard body input to remain bounded (< 280.dp) with positive height, got ${bodyBounds.height}",
            bodyBounds.height > 0.dp && bodyBounds.height < 280.dp,
        )
        val _ = composeRule.onNodeWithTag("notecard_editor_size_counter")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
