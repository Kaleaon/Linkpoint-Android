package app.linkpoint.viewer.ui

import android.app.Application
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class InventoryTexturePreviewExportDismissGuardRobolectricTest {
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

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(host: ViewerHost, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<InventoryState>
        flow.value = state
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
    fun texturePreviewBlocksDismissalAndDisablesFooterCloseWhileExporting() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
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
            setInventory(host, InventoryState(items = mapOf(folderId to listOf(item))))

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
                            host = host,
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
                composeRule.onAllNodes(hasTestTag("texture_preview_save_as"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            assertNotNull(softKeyHost.activeEntry.value?.right)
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
                softKeyHost.activeEntry.value?.right != null
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("texture_preview_footer_close").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertTrue("Footer Close button must dismiss once export finishes", dismissed)
        } finally {
            host.close()
        }
    }
}
