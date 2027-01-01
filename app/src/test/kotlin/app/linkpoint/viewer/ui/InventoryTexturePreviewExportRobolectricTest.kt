package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class InventoryTexturePreviewExportRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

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
                    loadTexture = { sampleTextureData() },
                    decodeDispatcher = Dispatchers.Main.immediate,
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
                    loadTexture = { sampleTextureData() },
                    decodeDispatcher = Dispatchers.Main.immediate,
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
                    loadTexture = { sampleTextureData() },
                    decodeDispatcher = Dispatchers.Main.immediate,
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

    @Test
    fun constrainedTierCapsPreviewPreservesMetadataAndEvictsOnMemoryTrim() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val previousTier = app.host._deviceTier.value
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Large Brick Albedo",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        setInventory(app.host, InventoryState(items = mapOf(folderId to listOf(item))))

        val requestedDims = mutableListOf<Int>()
        val allocatedBitmaps = mutableListOf<Bitmap>()
        val largeTexture = TextureData(
            width = 1024,
            height = 1024,
            hasAlpha = false,
            levels = listOf(ByteArray(1024 * 1024 * 4) { 0x55.toByte() }),
            isTopDown = true,
        )

        try {
            app.host._deviceTier.value = DeviceTier.CONSTRAINED
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryTexturePreviewDialog(
                        host = app.host,
                        item = item,
                        onDismiss = {},
                        decodeDispatcher = Dispatchers.Main.immediate,
                        loadPreviewTexture = { _, targetMaxDim ->
                            requestedDims.add(targetMaxDim)
                            largeTexture
                        },
                        onPreviewBitmapAllocated = { allocatedBitmaps.add(it) },
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                allocatedBitmaps.isNotEmpty()
            }
            composeRule.waitForIdle()

            assertEquals(listOf(512), requestedDims)
            val previewBmp = allocatedBitmaps.single()
            assertEquals(512, previewBmp.width)
            assertEquals(512, previewBmp.height)
            assertFalse(previewBmp.isRecycled)
            // Original asset dimensions remain displayed even though preview bitmap is downscaled.
            val _ = composeRule.onNodeWithText("1024", substring = true).assertIsDisplayed()

            app.host.trimMemory(MemoryTrimTier.NORMAL)
            composeRule.waitUntil(timeoutMillis = 5_000) {
                previewBmp.isRecycled
            }
            composeRule.waitForIdle()

            assertTrue("Expected preview bitmap recycled on memory trim", previewBmp.isRecycled)
            composeRule.onNodeWithTag("texture_preview_save_as").assertDoesNotExist()
        } finally {
            app.host._deviceTier.value = previousTier
        }
    }

    @Test
    fun previewDialogRecyclesBitmapOnDismissAssetChangeAndReloadRetry() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val secondAssetId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc")
        val firstItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Texture One",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        val secondItem = firstItem.copy(
            id = UUID.randomUUID(),
            name = "Texture Two",
            assetId = secondAssetId,
        )
        setInventory(app.host, InventoryState(items = mapOf(folderId to listOf(firstItem, secondItem))))

        var showDialog by mutableStateOf(true)
        var activeItem by mutableStateOf(firstItem)
        var failNextLoad = false
        val allocatedBitmaps = mutableListOf<Bitmap>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showDialog) {
                    InventoryTexturePreviewDialog(
                        host = app.host,
                        item = activeItem,
                        onDismiss = { showDialog = false },
                        loadTexture = {
                            if (failNextLoad) {
                                failNextLoad = false
                                null
                            } else {
                                sampleTextureData()
                            }
                        },
                        decodeDispatcher = Dispatchers.Main.immediate,
                        onPreviewBitmapAllocated = { allocatedBitmaps.add(it) },
                    )
                }
            }
        }

        // Initial load allocates first bitmap.
        composeRule.waitUntil(timeoutMillis = 5_000) { allocatedBitmaps.size == 1 }
        val firstBitmap = allocatedBitmaps[0]
        assertFalse(firstBitmap.isRecycled)

        // Switching to a second asset that fails first recycles the first bitmap and shows Retry.
        failNextLoad = true
        activeItem = secondItem
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("texture_preview_retry"),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue("Expected first preview bitmap recycled on asset change", firstBitmap.isRecycled)

        // Clicking Retry increments reloadNonce and decodes a fresh second bitmap.
        val _ = composeRule.onNodeWithTag("texture_preview_retry").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { allocatedBitmaps.size == 2 }
        val secondBitmap = allocatedBitmaps[1]
        assertFalse(secondBitmap.isRecycled)

        // Dismissing the dialog recycles the active preview bitmap.
        showDialog = false
        composeRule.waitForIdle()
        assertTrue("Expected second preview bitmap recycled on dismiss", secondBitmap.isRecycled)
    }

    @Test
    fun exportFullResolutionTextureExportsFullResPngAndTgaAndRecyclesTempBitmap() {
        val fullWidth = 600
        val fullHeight = 600
        val rgba = ByteArray(fullWidth * fullHeight * 4) { index ->
            when (index % 4) {
                0 -> 200.toByte()
                1 -> 100.toByte()
                2 -> 50.toByte()
                else -> 255.toByte()
            }
        }
        val fullResTexture = TextureData(
            width = fullWidth,
            height = fullHeight,
            hasAlpha = true,
            levels = listOf(rgba),
            isTopDown = true,
        )

        var tempPngBitmap: Bitmap? = null
        val pngBytes = ByteArrayOutputStream()
        val pngResult = runBlocking {
            exportFullResolutionTexture(
                format = TextureExportFormat.PNG,
                loadFullResTexture = { fullResTexture },
                writeOutput = { writer ->
                    writer(pngBytes)
                    Result.success(Unit)
                },
                downloadFailedMessage = "download failed",
                bufferEmptyMessage = "buffer empty",
                encodeFailedMessage = "encode failed",
                decodeDispatcher = Dispatchers.Main.immediate,
                ioDispatcher = Dispatchers.Main.immediate,
                onTempPngBitmapAllocated = { tempPngBitmap = it },
            )
        }
        assertTrue(pngResult.isSuccess)
        assertNotNull("Expected temporary PNG bitmap to be allocated", tempPngBitmap)
        assertTrue("Expected temporary PNG bitmap recycled in finally", tempPngBitmap!!.isRecycled)
        val decodedPng = BitmapFactory.decodeByteArray(pngBytes.toByteArray(), 0, pngBytes.size())
        assertNotNull(decodedPng)
        assertEquals(fullWidth, decodedPng.width)
        assertEquals(fullHeight, decodedPng.height)
        decodedPng.recycle()

        var tgaTempBitmap: Bitmap? = null
        val tgaBytes = ByteArrayOutputStream()
        val tgaResult = runBlocking {
            exportFullResolutionTexture(
                format = TextureExportFormat.TGA,
                loadFullResTexture = { fullResTexture },
                writeOutput = { writer ->
                    writer(tgaBytes)
                    Result.success(Unit)
                },
                downloadFailedMessage = "download failed",
                bufferEmptyMessage = "buffer empty",
                encodeFailedMessage = "encode failed",
                decodeDispatcher = Dispatchers.Main.immediate,
                ioDispatcher = Dispatchers.Main.immediate,
                onTempPngBitmapAllocated = { tgaTempBitmap = it },
            )
        }
        assertTrue(tgaResult.isSuccess)
        assertNull("TGA export should not allocate a temporary PNG Bitmap", tgaTempBitmap)
        val rawTga = tgaBytes.toByteArray()
        assertTrue("Expected valid TGA header + pixels", rawTga.size > 18)
        val tgaWidth = (rawTga[12].toInt() and 0xFF) or ((rawTga[13].toInt() and 0xFF) shl 8)
        val tgaHeight = (rawTga[14].toInt() and 0xFF) or ((rawTga[15].toInt() and 0xFF) shl 8)
        assertEquals(fullWidth, tgaWidth)
        assertEquals(fullHeight, tgaHeight)
    }

    @Test
    fun aspectRatioPresetsUpdatePreviewImageBoundsAndResetOnAssetSwitch() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val secondAssetId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd")
        val firstItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Club Poster 16x9",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        val secondItem = firstItem.copy(
            id = UUID.randomUUID(),
            name = "Square Tile",
            assetId = secondAssetId,
        )
        setInventory(app.host, InventoryState(items = mapOf(folderId to listOf(firstItem, secondItem))))

        var activeItem by mutableStateOf(firstItem)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryTexturePreviewDialog(
                    host = app.host,
                    item = activeItem,
                    onDismiss = {},
                    loadTexture = { sampleTextureData() },
                    decodeDispatcher = Dispatchers.Main.immediate,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("texture_preview_aspect_original"),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("texture_preview_aspect_original")
            .assertIsDisplayed()
            .assertIsSelected()

        // Selecting 16:9 updates the rendered image bounds to ~16:9.
        val _ = composeRule.onNodeWithTag("texture_preview_aspect_16_9").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("texture_preview_aspect_16_9").assertIsSelected()
        val bounds16x9 = composeRule.onNodeWithTag("texture_preview_image").getUnclippedBoundsInRoot()
        val ratio16x9 = bounds16x9.width.value / bounds16x9.height.value
        assertEquals(16f / 9f, ratio16x9, 0.08f)

        // Selecting 1:1 updates the rendered image bounds to ~1:1.
        val _ = composeRule.onNodeWithTag("texture_preview_aspect_1_1").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("texture_preview_aspect_1_1").assertIsSelected()
        val bounds1x1 = composeRule.onNodeWithTag("texture_preview_image").getUnclippedBoundsInRoot()
        val ratio1x1 = bounds1x1.width.value / bounds1x1.height.value
        assertEquals(1f, ratio1x1, 0.08f)

        // Selecting 9:16 updates the rendered image bounds to ~9:16.
        val _ = composeRule.onNodeWithTag("texture_preview_aspect_9_16").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("texture_preview_aspect_9_16").assertIsSelected()
        val bounds9x16 = composeRule.onNodeWithTag("texture_preview_image").getUnclippedBoundsInRoot()
        val ratio9x16 = bounds9x16.width.value / bounds9x16.height.value
        assertEquals(9f / 16f, ratio9x16, 0.08f)

        // Switching to a different asset resets the selected aspect ratio back to Original.
        activeItem = secondItem
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("texture_preview_aspect_original"),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("texture_preview_aspect_original").assertIsSelected()
    }

    @Test
    fun refreshAndRetryEvictTextureCacheBeforeReloading() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Stale Cached Texture",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        setInventory(app.host, InventoryState(items = mapOf(folderId to listOf(item))))

        val evictedIds = mutableListOf<UUID>()
        var loadCount = 0
        var pendingGate: CompletableDeferred<TextureData?>? = null
        var failNextLoad = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryTexturePreviewDialog(
                    host = app.host,
                    item = item,
                    onDismiss = {},
                    loadTexture = {
                        loadCount++
                        val gate = pendingGate
                        if (gate != null) {
                            pendingGate = null
                            gate.await()
                        } else if (failNextLoad) {
                            failNextLoad = false
                            null
                        } else {
                            sampleTextureData()
                        }
                    },
                    decodeDispatcher = Dispatchers.Main.immediate,
                    onEvictTexture = { evictedIds.add(it) },
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) { loadCount == 1 }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("texture_preview_refresh")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Refresh")

        // Select 16:9 and verify Refresh evicts cache, disables while loading, and keeps 16:9.
        val _ = composeRule.onNodeWithTag("texture_preview_aspect_16_9").performClick()
        composeRule.waitForIdle()

        val gate = CompletableDeferred<TextureData?>()
        pendingGate = gate
        val _ = composeRule.onNodeWithTag("texture_preview_refresh").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { loadCount == 2 }
        composeRule.waitForIdle()

        assertEquals(listOf(assetId), evictedIds)
        val _ = composeRule.onNodeWithTag("texture_preview_refresh")
            .assertIsDisplayed()
            .assertIsNotEnabled()

        val _ = gate.complete(sampleTextureData())
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("texture_preview_aspect_16_9"),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("texture_preview_refresh").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("texture_preview_aspect_16_9").assertIsSelected()

        // Force a decode failure on the next refresh -> Refresh hides and Retry appears.
        failNextLoad = true
        val _ = composeRule.onNodeWithTag("texture_preview_refresh").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("texture_preview_retry"),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("texture_preview_refresh").assertDoesNotExist()
        assertEquals(listOf(assetId, assetId), evictedIds)

        // Clicking Retry also evicts cache before reloading.
        val _ = composeRule.onNodeWithTag("texture_preview_retry").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { loadCount == 4 }
        composeRule.waitForIdle()
        assertEquals(listOf(assetId, assetId, assetId), evictedIds)
        val _ = composeRule.onNodeWithTag("texture_preview_refresh")
            .assertIsDisplayed()
            .assertIsEnabled()
    }

    @Test
    fun aspectRatioChipsWrapCleanlyInsideNarrow320dpContainer() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Narrow Poster",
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
                Box(modifier = Modifier.width(320.dp)) {
                    InventoryTexturePreviewDialog(
                        host = app.host,
                        item = item,
                        onDismiss = {},
                        loadTexture = { sampleTextureData() },
                        decodeDispatcher = Dispatchers.Main.immediate,
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("texture_preview_aspect_9_16"),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("texture_preview_aspect_9_16").performScrollTo()
        composeRule.waitForIdle()

        val rowBounds = composeRule.onNodeWithTag("texture_preview_aspect_ratio_row")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val firstChipBounds = composeRule.onNodeWithTag("texture_preview_aspect_original")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val lastChipBounds = composeRule.onNodeWithTag("texture_preview_aspect_9_16")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected 9:16 chip (${lastChipBounds.right}) to stay within aspect ratio row (${rowBounds.right})",
            lastChipBounds.right <= rowBounds.right + 1.dp,
        )
        assertTrue(
            "Expected 9:16 chip (${lastChipBounds.top}) to wrap onto a lower row below Original (${firstChipBounds.bottom})",
            lastChipBounds.top >= firstChipBounds.bottom - 1.dp,
        )
    }

    @Test
    fun texturePreviewBlocksDismissalAndDisablesFooterCloseWhileExporting() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Export Guard Texture",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        setInventory(app.host, InventoryState(items = mapOf(folderId to listOf(item))))

        val exportStarted = CompletableDeferred<Unit>()
        val releaseExport = CompletableDeferred<TextureData?>()
        var loadCalls = 0
        var dismissed = false
        val softKeyHost = SoftKeyHost()
        val fakeRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    val _ = dispatchResult(requestCode, Uri.parse("content://linkpoint.test/export.png"))
                }
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides fakeRegistryOwner,
                    LocalSoftKeyRegistry provides softKeyHost,
                ) {
                    InventoryTexturePreviewDialog(
                        host = app.host,
                        item = item,
                        onDismiss = { dismissed = true },
                        loadTexture = {
                            loadCalls++
                            if (loadCalls == 1) {
                                sampleTextureData()
                            } else {
                                val _ = exportStarted.complete(Unit)
                                releaseExport.await()
                            }
                        },
                        decodeDispatcher = Dispatchers.Main.immediate,
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("texture_preview_save_as"),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)
        val _ = composeRule.onNodeWithTag("texture_preview_footer_close").assertIsEnabled()

        val _ = composeRule.onNodeWithTag("texture_preview_save_as").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { exportStarted.isCompleted }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("texture_preview_footer_close").assertIsNotEnabled()
        assertNull(
            "Expected no Close right soft key while texture export is active",
            softKeyHost.activeEntry.value?.right,
        )
        assertFalse("Sheet must not dismiss while isExporting is true", dismissed)

        val _ = releaseExport.complete(null)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            softKeyHost.activeEntry.value?.right?.label == "Close"
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("texture_preview_footer_close").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertTrue("Footer Close button must dismiss once export finishes", dismissed)
    }
}
