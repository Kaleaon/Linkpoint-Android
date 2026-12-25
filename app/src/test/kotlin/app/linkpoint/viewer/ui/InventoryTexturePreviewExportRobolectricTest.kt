package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class InventoryTexturePreviewExportRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    // The injected decoder returns a tiny in-memory image. Complete the real bitmap
    // conversion without racing Compose's loading/idle loop against a worker thread.
    private val bitmapDispatcher = UnconfinedTestDispatcher()

    private val folderId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
    private val assetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(host: ViewerHost, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    private fun sampleTextureData(isTopDown: Boolean = false): TextureData {
        // 2x2 RGBA8:
        // If bottom-up (isTopDown == false):
        //   row 0 (bottom): green (0,255,0,255), blue (0,0,255,128)
        //   row 1 (top):    red (255,0,0,255),   white (255,255,255,64)
        val rgba = byteArrayOf(
            0, 255.toByte(), 0, 255.toByte(), 0, 0, 255.toByte(), 128.toByte(),
            255.toByte(), 0, 0, 255.toByte(), 255.toByte(), 255.toByte(), 255.toByte(), 64,
        )
        return TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(rgba),
            isTopDown = isTopDown,
        )
    }

    @Test
    fun fullPermTextureEnablesSaveAsAndSwitchesBetweenPngAndTga() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Oak Planks Diffuse",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        setInventory(app.host, InventoryState(items = mapOf(folderId to listOf(item))))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryTexturePreviewDialog(
                    host = app.host,
                    item = item,
                    onDismiss = {},
                    bitmapDispatcher = bitmapDispatcher,
                    loadTexture = { sampleTextureData() },
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("texture_preview_save_as"),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("texture_preview_format_png")
            .assertIsDisplayed()
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("texture_preview_format_tga")
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("texture_preview_save_as")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Save As PNG")

        val _ = composeRule.onNodeWithTag("texture_preview_format_tga").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("texture_preview_format_tga").assertIsSelected()
        val _ = composeRule.onNodeWithTag("texture_preview_save_as").assertTextContains("Save As TGA")
        composeRule.onNodeWithTag("texture_preview_save_restricted_note").assertDoesNotExist()
    }

    @Test
    fun restrictedTextureHidesSaveAsAndShowsFullPermsNote() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val noTransItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Restricted Bark",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        setInventory(app.host, InventoryState(items = mapOf(folderId to listOf(noTransItem))))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryTexturePreviewDialog(
                    host = app.host,
                    item = noTransItem,
                    onDismiss = {},
                    bitmapDispatcher = bitmapDispatcher,
                    loadTexture = { sampleTextureData() },
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("texture_preview_save_restricted_note"),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("texture_preview_save_restricted_note").assertIsDisplayed()
        composeRule.onNodeWithTag("texture_preview_save_as").assertDoesNotExist()
        composeRule.onNodeWithTag("texture_preview_format_png").assertDoesNotExist()
        composeRule.onNodeWithTag("texture_preview_format_tga").assertDoesNotExist()
    }

    @Test
    fun syntheticEmbeddedNotecardTextureHidesSaveAsEvenWithDefaultMasks() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val embeddedItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = Messages.NULL_UUID,
            name = "Notecard Embedded Texture",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
        )
        setInventory(app.host, InventoryState(items = mapOf(Messages.NULL_UUID to listOf(embeddedItem))))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryTexturePreviewDialog(
                    host = app.host,
                    item = embeddedItem,
                    onDismiss = {},
                    bitmapDispatcher = bitmapDispatcher,
                    loadTexture = { sampleTextureData() },
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("texture_preview_save_restricted_note"),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("texture_preview_save_restricted_note").assertIsDisplayed()
        composeRule.onNodeWithTag("texture_preview_save_as").assertDoesNotExist()
    }

    @Test
    fun textureDataToAndroidBitmapPreservesOrientationAndCompressesLosslessPng() {
        val bottomUpBitmap = textureDataToAndroidBitmap(sampleTextureData(isTopDown = false))
        assertNotNull(bottomUpBitmap)
        val bmp = bottomUpBitmap!!
        assertEquals(2, bmp.width)
        assertEquals(2, bmp.height)
        // Top-left pixel (0, 0) comes from bottom-up row 1 -> red (255, 0, 0, 255)
        assertEquals(Color.argb(255, 255, 0, 0), bmp.getPixel(0, 0))
        // Bottom-left pixel (0, 1) comes from bottom-up row 0 -> green (0, 255, 0, 255)
        assertEquals(Color.argb(255, 0, 255, 0), bmp.getPixel(0, 1))

        // Top-down texture keeps row 0 at y = 0
        val topDownBitmap = textureDataToAndroidBitmap(sampleTextureData(isTopDown = true))!!
        assertEquals(Color.argb(255, 0, 255, 0), topDownBitmap.getPixel(0, 0))
        assertEquals(Color.argb(255, 255, 0, 0), topDownBitmap.getPixel(0, 1))

        // Lossless PNG round-trip
        val pngOut = ByteArrayOutputStream()
        val ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, pngOut)
        assertEquals(true, ok)
        val pngBytes = pngOut.toByteArray()
        val decoded = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
        assertNotNull(decoded)
        assertEquals(2, decoded.width)
        assertEquals(2, decoded.height)
        assertEquals(Color.argb(255, 255, 0, 0), decoded.getPixel(0, 0))
        assertEquals(Color.argb(255, 0, 255, 0), decoded.getPixel(0, 1))
    }
}
