package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.WearableTextureSlotSpec
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
class RlvaTexturePreviewGatingRobolectricTest {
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

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(host: ViewerHost, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(host: ViewerHost, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyRlvaCommand(host: ViewerHost, command: String) {
        val controllerId = UUID.fromString("dddd0000-0000-4000-8000-000000000001")
        val _ = host.session.rlva.processCommand(controllerId, "Collar", command)
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        flow.value = host.session.rlva.activeRestrictions()
    }

    private fun solidTextureData(width: Int = 16, height: Int = 16): TextureData {
        val rgba = ByteArray(width * height * 4) { idx ->
            when (idx % 4) {
                0 -> 200.toByte()
                1 -> 120.toByte()
                2 -> 60.toByte()
                else -> 255.toByte()
            }
        }
        return TextureData(
            width = width,
            height = height,
            hasAlpha = false,
            levels = listOf(rgba),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedRemoteTextureInRamCache(host: ViewerHost, textureId: UUID, data: TextureData = solidTextureData()) {
        val fullCacheField = TextureFetcher::class.java.getDeclaredField("fullCache").apply {
            isAccessible = true
        }
        val fullCache = fullCacheField.get(host.textures) as ConcurrentHashMap<Any, Any>
        val usageCacheKeyClass = Class.forName("app.linkpoint.core.image.TextureFetcher\$UsageCacheKey")
        val ctor = usageCacheKeyClass.getDeclaredConstructor(UUID::class.java, TextureUsage::class.java).apply {
            isAccessible = true
        }
        val key = ctor.newInstance(textureId, TextureUsage.LINEAR_DATA)
        val _ = fullCache.put(key, CompletableDeferred(Result.success(data)))
    }

    private fun awaitNodeWithTag(tag: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun profileTexturePreviewAndInventoryTexturePickerGateOnViewTextureLock() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_viewtexture_profile_picker_test")
        setConnectionState(host, ConnectionState.CONNECTED)

        val rootId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val texturesFolderId = UUID.fromString("10000000-0000-4000-8000-000000000002")
        val itemId = UUID.fromString("10000000-0000-4000-8000-000000000003")
        val assetId = UUID.fromString("10000000-0000-4000-8000-000000000004")

        seedRemoteTextureInRamCache(host, assetId)
        host.textures.resetCacheTelemetry()

        val item = InventoryItem(
            id = itemId,
            parentId = texturesFolderId,
            name = "Velvet Swatch",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "Fabric",
            assetId = assetId,
        )
        setInventory(
            host,
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    texturesFolderId to InventoryFolder(texturesFolderId, rootId, "Textures", 0, 1),
                ),
                items = mapOf(texturesFolderId to listOf(item)),
                loaded = setOf(rootId, texturesFolderId),
            ),
        )

        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@viewtexture=n")

        var selectedTexture: UUID? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryTexturePickerDialog(
                    host = host,
                    slot = ProfilePortraitSlot.SECOND_LIFE,
                    onSelectTexture = { selectedTexture = it },
                    onDismiss = {},
                    filterDispatcher = Dispatchers.Unconfined,
                    onFetchFolders = {},
                    onFetchFolder = { _, _ -> },
                )
            }
        }

        val bannerTag = "profile_texture_picker_rlva_texture_locked_banner"
        val imageTag = "profile_texture_picker_thumbnail_image_$itemId"
        val placeholderTag = "profile_texture_picker_thumbnail_placeholder_$itemId"

        awaitNodeWithTag(bannerTag)
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.world_rlva_texture_view_locked_message)).assertIsDisplayed()
        awaitNodeWithTag(placeholderTag)
        assertTrue(
            "No texture bitmap should render while @viewtexture=n is active",
            composeRule.onAllNodesWithTag(imageTag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
        assertEquals(
            "Zero calls to host.textures.awaitTexture should occur while @viewtexture=n is active",
            0L,
            host.textures.cacheHitCount,
        )

        // Selection by name remains functional while @viewtexture=n is active.
        val _ = composeRule.onNodeWithText("Velvet Swatch").assertIsDisplayed().performClick()
        assertEquals(assetId, selectedTexture)

        // Clearing @viewtexture=n hides the banner and loads the texture preview reactively.
        host.session.clearRlvaRestrictions()
        awaitNodeWithTag(imageTag)
        assertTrue(
            composeRule.onAllNodesWithTag(bannerTag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(host.textures.cacheHitCount > 0L)

        // Activating @viewtexture=n while open clears visible bitmaps and restores locked placeholders.
        applyRlvaCommand(host, "@viewtexture=n")
        awaitNodeWithTag(bannerTag)
        awaitNodeWithTag(placeholderTag)
        assertTrue(
            composeRule.onAllNodesWithTag(imageTag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )

        // Disabling RLVa restores texture previews even if @viewtexture=n was set.
        host.setRlvaEnabled(false)
        awaitNodeWithTag(imageTag)
        assertTrue(
            composeRule.onAllNodesWithTag(bannerTag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )

        // Re-enabling RLVa with @showinv=n keeps InventoryTexturePickerDialog gated by RlvaInventoryLockedModalDialog.
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("profile_texture_picker_rlva_locked")
    }

    @Test
    fun wearableTextureThumbnailAndAppearanceTexturePickerGateOnViewTextureLock() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_viewtexture_appearance_picker_test")
        setConnectionState(host, ConnectionState.CONNECTED)

        val itemId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val assetId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val parentId = UUID.fromString("20000000-0000-4000-8000-000000000003")

        seedRemoteTextureInRamCache(host, assetId)
        host.textures.resetCacheTelemetry()

        val texItem = InventoryItem(
            id = itemId,
            parentId = parentId,
            name = "Linen Weave",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
        )
        val slotSpec = WearableTextureSlotSpec(
            teIndex = AvatarTextureSlots.UPPER_BODYPAINT,
            wearableType = WearableType.SKIN,
            label = "Upper Body",
        )

        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@viewtexture=n")

        var appliedUuid: UUID? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                AppearanceTexturePickerDialog(
                    host = host,
                    activeTextureSlot = slotSpec,
                    canEditTextures = true,
                    manualTextureUuid = "",
                    onManualTextureUuidChange = {},
                    inventoryTextures = listOf(texItem),
                    onApplyTexture = { appliedUuid = it },
                    onDismiss = {},
                )
            }
        }

        val bannerTag = "appearance_texture_picker_rlva_texture_locked_banner"
        val imageTag = "appearance_picker_thumbnail_image_$itemId"
        val placeholderTag = "appearance_picker_thumbnail_placeholder_$itemId"

        awaitNodeWithTag(bannerTag)
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.world_rlva_texture_view_locked_message)).assertIsDisplayed()
        awaitNodeWithTag(placeholderTag)
        assertTrue(
            "No wearable thumbnail bitmap should render while @viewtexture=n is active",
            composeRule.onAllNodesWithTag(imageTag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
        assertEquals(0L, host.textures.cacheHitCount)

        // Selection by name remains functional while @viewtexture=n is active.
        val _ = composeRule.onNodeWithText("Linen Weave").assertIsDisplayed().performClick()
        assertEquals(assetId, appliedUuid)

        // Clearing @viewtexture=n loads the thumbnail bitmap reactively.
        host.session.clearRlvaRestrictions()
        awaitNodeWithTag(imageTag)
        assertTrue(
            composeRule.onAllNodesWithTag(bannerTag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(host.textures.cacheHitCount > 0L)

        // Re-activating @viewtexture=n mid-session clears the bitmap and reverts to placeholder.
        applyRlvaCommand(host, "@viewtexture=n")
        awaitNodeWithTag(bannerTag)
        awaitNodeWithTag(placeholderTag)
        assertTrue(
            composeRule.onAllNodesWithTag(imageTag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun inventoryThumbnailPreviewGatesOnViewTextureLock() {
        val host = createHost("rlva_viewtexture_inventory_thumb_test")
        val assetId = UUID.fromString("30000000-0000-4000-8000-000000000001")

        seedRemoteTextureInRamCache(host, assetId)
        host.textures.resetCacheTelemetry()

        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@viewtexture=n")

        val imageTag = "inv_thumb_image"
        val placeholderTag = "inv_thumb_placeholder"

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryThumbnailPreview(
                    host = host,
                    textureId = assetId,
                    contentDescription = "Sample Thumbnail",
                    fallbackIcon = LinkpointIcons.Inventory.Texture,
                    imageTestTag = imageTag,
                    placeholderTestTag = placeholderTag,
                )
            }
        }

        awaitNodeWithTag(placeholderTag)
        assertTrue(composeRule.onAllNodesWithTag(imageTag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertEquals(0L, host.textures.cacheHitCount)

        // Unlocking loads the bitmap.
        host.session.clearRlvaRestrictions()
        awaitNodeWithTag(imageTag)
        assertTrue(host.textures.cacheHitCount > 0L)

        // Re-locking mid-session clears the bitmap immediately.
        applyRlvaCommand(host, "@viewtexture=n")
        awaitNodeWithTag(placeholderTag)
        assertTrue(composeRule.onAllNodesWithTag(imageTag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun changeThumbnailSheetGatesOnViewTextureLock() {
        val host = createHost("rlva_viewtexture_change_thumb_sheet_test")
        val itemId = UUID.fromString("40000000-0000-4000-8000-000000000001")
        val parentId = UUID.fromString("40000000-0000-4000-8000-000000000002")
        val thumbAssetId = UUID.fromString("40000000-0000-4000-8000-000000000003")

        seedRemoteTextureInRamCache(host, thumbAssetId)
        host.textures.resetCacheTelemetry()

        val item = InventoryItem(
            id = itemId,
            parentId = parentId,
            name = "Crystal Lamp",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            thumbnailId = thumbAssetId,
        )

        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@viewtexture=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ChangeThumbnailSheet(
                    host = host,
                    target = ChangeThumbnailTarget.Item(item),
                    onDismiss = {},
                    onStatusMessage = { _, _ -> },
                    aisSupportedOverride = true,
                )
            }
        }

        awaitNodeWithTag("change_thumbnail_preview_placeholder")
        assertTrue(
            composeRule.onAllNodesWithTag("change_thumbnail_preview_image", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty(),
        )
        assertEquals(0L, host.textures.cacheHitCount)

        // Clearing @viewtexture=n loads the preview bitmap.
        host.session.clearRlvaRestrictions()
        awaitNodeWithTag("change_thumbnail_preview_image")
        assertTrue(host.textures.cacheHitCount > 0L)

        // Re-activating @viewtexture=n mid-session clears the preview bitmap and reverts to locked placeholder.
        applyRlvaCommand(host, "@viewtexture=n")
        awaitNodeWithTag("change_thumbnail_preview_placeholder")
        assertTrue(
            composeRule.onAllNodesWithTag("change_thumbnail_preview_image", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun buildMaterialEnvironmentLoadPreviewTextureBitmapGatesOnViewTextureLock() = runTest {
        val host = createHost("rlva_viewtexture_build_material_env_test")
        val remoteTextureId = UUID.fromString("50000000-0000-4000-8000-000000000001")
        seedRemoteTextureInRamCache(host, remoteTextureId)
        host.textures.resetCacheTelemetry()

        val (localEntry, _) = host.session.localTextures.register(
            displayName = "local_build_swatch.png",
            width = 16,
            height = 16,
            rgbaBottomUp = solidTextureData().levels.first(),
            hasAlpha = false,
        )

        val env = BuildMaterialEnvironment.Live(host)
        try {
            host.setRlvaEnabled(true)
            applyRlvaCommand(host, "@viewtexture=n")

            // Remote texture is blocked with zero awaitTexture calls.
            assertNull(env.loadPreviewTextureBitmap(remoteTextureId))
            assertEquals(0L, host.textures.cacheHitCount)

            // Local texture preview remains available.
            val localBitmap = env.loadPreviewTextureBitmap(localEntry.id)
            assertNotNull(localBitmap)
            localBitmap?.recycle()

            // Clearing @viewtexture=n restores remote texture previews.
            host.session.clearRlvaRestrictions()
            val unlockedBitmap = env.loadPreviewTextureBitmap(remoteTextureId)
            assertNotNull(unlockedBitmap)
            unlockedBitmap?.recycle()
            assertTrue(host.textures.cacheHitCount > 0L)

            // Disabling RLVa also allows remote texture previews even when @viewtexture=n is set.
            applyRlvaCommand(host, "@viewtexture=n")
            host.setRlvaEnabled(false)
            val disabledRlvaBitmap = env.loadPreviewTextureBitmap(remoteTextureId)
            assertNotNull(disabledRlvaBitmap)
            disabledRlvaBitmap?.recycle()
        } finally {
            host.removeLocalTexture(localEntry.id)
        }
    }
}
