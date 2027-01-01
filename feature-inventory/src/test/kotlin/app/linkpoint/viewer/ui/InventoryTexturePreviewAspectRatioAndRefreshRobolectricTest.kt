package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InventoryTexturePreviewAspectRatioAndRefreshRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val folderId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
    private val assetId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureInventoryR.string.commerce_inv_texture_load_failed
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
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
    fun aspectRatioPresetsUpdatePreviewImageBoundsAndResetOnAssetSwitch() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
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

            var activeItem by mutableStateOf(firstItem)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryTexturePreviewDialog(
                        host = host,
                        item = activeItem,
                        onDismiss = {},
                        loadTexture = { sampleTextureData() },
                        decodeDispatcher = Dispatchers.Main.immediate,
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasTestTag("texture_preview_aspect_original"))
                    .fetchSemanticsNodes()
                    .isNotEmpty()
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
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasTestTag("texture_preview_aspect_original"))
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("texture_preview_aspect_original").assertIsSelected()
        } finally {
            host.close()
        }
    }

    @Test
    fun refreshAndRetryEvictTextureCacheBeforeReloading() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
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

            val evictedIds = mutableListOf<UUID>()
            var loadCount = 0
            var pendingGate: CompletableDeferred<TextureData?>? = null
            var failNextLoad = false

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryTexturePreviewDialog(
                        host = host,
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

            composeRule.waitUntil(timeoutMillis = 5_000L) { loadCount == 1 }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("texture_preview_refresh")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertHeightIsAtLeast(48.dp)
                .assertTextContains("Refresh")

            // Select 16:9 and verify Refresh evicts cache, disables while loading, and preserves 16:9.
            val _ = composeRule.onNodeWithTag("texture_preview_aspect_16_9").performClick()
            composeRule.waitForIdle()

            val gate = CompletableDeferred<TextureData?>()
            pendingGate = gate
            val _ = composeRule.onNodeWithTag("texture_preview_refresh").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { loadCount == 2 }
            composeRule.waitForIdle()

            assertEquals(listOf(assetId), evictedIds)
            val _ = composeRule.onNodeWithTag("texture_preview_refresh")
                .assertIsDisplayed()
                .assertIsNotEnabled()

            val _ = gate.complete(sampleTextureData())
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasTestTag("texture_preview_aspect_16_9"))
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("texture_preview_refresh").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("texture_preview_aspect_16_9").assertIsSelected()

            // Force a decode failure on the next refresh -> Refresh hides and Retry appears.
            failNextLoad = true
            val _ = composeRule.onNodeWithTag("texture_preview_refresh").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasTestTag("texture_preview_retry"))
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            composeRule.onNodeWithTag("texture_preview_refresh").assertDoesNotExist()
            assertEquals(listOf(assetId, assetId), evictedIds)

            // Clicking Retry also evicts cache before reloading.
            val _ = composeRule.onNodeWithTag("texture_preview_retry").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { loadCount == 4 }
            composeRule.waitForIdle()
            assertEquals(listOf(assetId, assetId, assetId), evictedIds)
            val _ = composeRule.onNodeWithTag("texture_preview_refresh")
                .assertIsDisplayed()
                .assertIsEnabled()
        } finally {
            host.close()
        }
    }

    @Test
    fun aspectRatioChipsWrapCleanlyInsideNarrow320dpContainer() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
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

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        InventoryTexturePreviewDialog(
                            host = host,
                            item = item,
                            onDismiss = {},
                            loadTexture = { sampleTextureData() },
                            decodeDispatcher = Dispatchers.Main.immediate,
                        )
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasTestTag("texture_preview_aspect_9_16"))
                    .fetchSemanticsNodes()
                    .isNotEmpty()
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
        } finally {
            host.close()
        }
    }
}
