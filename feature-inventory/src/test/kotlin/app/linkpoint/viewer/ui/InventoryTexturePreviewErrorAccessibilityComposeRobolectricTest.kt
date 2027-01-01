package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
class InventoryTexturePreviewErrorAccessibilityComposeRobolectricTest {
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
                if (id != 0) id else FeatureInventoryR.string.commerce_inv_texture_load_failed
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun textureDecodeErrorRendersAssertiveInlineStatusBanner() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val item = InventoryItem(
                id = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"),
                parentId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"),
                name = "Broken Texture",
                assetType = InventoryActionLogic.ASSET_TEXTURE,
                invType = 0,
                description = "",
                assetId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc"),
                ownerMask = InventoryPermissions.PERM_CMT,
                baseMask = InventoryPermissions.PERM_CMT,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryTexturePreviewDialog(
                        host = host,
                        item = item,
                        onDismiss = {},
                        loadTexture = { null },
                        decodeDispatcher = Dispatchers.Unconfined,
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    composeRule.onNodeWithTag("texture_preview_decode_error").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            val _ = composeRule.onNodeWithTag("texture_preview_decode_error")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        } finally {
            host.close()
        }
    }
}
