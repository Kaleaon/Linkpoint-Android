package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.PendingInboundUpload
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Offline Robolectric Compose & Android codec tests verifying:
 * 1. `LocalTexturePickerSheet` lists, imports, applies, and removes textures when backed by an
 *    injected offline `StudioLocalAssetStore` with `host = null` (no active grid session).
 * 2. `AndroidLocalTexturePngCodec` round-trips PNG persistence and lazy re-hydration via Android
 *    `BitmapFactory` / `Bitmap.compress`.
 * 3. `ViewerHost.promoteLocalTextureToUpload` and `readLocalTexturePngBytes` resolve persisted
 *    `StudioLocalAssetStore` entries and read disk-backed PNG bytes directly.
 */
@RunWith(RobolectricTestRunner::class)
class StudioLocalAssetStoreRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun localTexturePickerSheetListsImportsAppliesAndRemovesOfflineWithoutGridSession() {
        val projectDir = tempFolder.newFolder("offline_picker_project")
        val offlineStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
            pngCodec = AndroidLocalTexturePngCodec,
        )

        // Pre-populate one persisted texture before opening the offline sheet.
        val existingBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val (existingEntry, _) = try {
            LocalTextureBitmapHelper.registerBitmap(
                registry = offlineStore,
                bitmap = existingBmp,
                displayName = "Offline Marble",
            )
        } finally {
            existingBmp.recycle()
        }

        // Prepare a second PNG file on disk to deliver via the Photo Picker ActivityResultRegistry.
        val pickedFile = File(tempFolder.root, "picked_tile.png")
        val pickedBmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        try {
            FileOutputStream(pickedFile).use { out ->
                val _ = pickedBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            pickedBmp.recycle()
        }
        val pickedUri = Uri.fromFile(pickedFile)

        val fakeRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    val _ = dispatchResult(requestCode, pickedUri)
                }
            }
        }

        val appliedEntries = ArrayList<LocalTextureEntry>()
        var dismissCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeRegistryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LocalTexturePickerSheet(
                        textureStore = offlineStore,
                        onApplyLocalTexture = { entry ->
                            val _ = appliedEntries.add(entry)
                            true
                        },
                        onPromoteToUpload = {},
                        onDismiss = { dismissCount += 1 },
                        undoTimeoutMs = 5_000L,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Lists the pre-existing offline texture with no ViewerHost / ViewerSession.
        composeRule.onNodeWithTag("local_texture_entry_${existingEntry.id}").assertIsDisplayed()

        // 2. Applies the listed offline texture.
        composeRule.onNodeWithTag("local_texture_apply_btn").performClick()
        composeRule.waitForIdle()
        assertEquals(1, appliedEntries.size)
        assertEquals(existingEntry.id, appliedEntries.first().id)
        assertEquals(1, dismissCount)

        // 3. Imports a new texture via Photo Picker into the offline store and applies it.
        composeRule.onNodeWithTag("local_texture_pick_photo_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { offlineStore.size == 2 }
        composeRule.waitForIdle()
        assertEquals(2, appliedEntries.size)
        val importedEntry = appliedEntries.last()
        assertTrue(LocalTextureRegistry.isLocalTextureId(importedEntry.id))
        assertTrue(offlineStore.pngFileFor(importedEntry.id).isFile)

        // 4. Removes an offline texture and flushes removal on close.
        composeRule.onNodeWithTag("local_texture_entry_${importedEntry.id}").assertIsDisplayed()
        composeRule.onAllNodesWithTag("local_texture_remove_btn")[0].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_texture_undo_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("local_texture_picker_close").performClick()
        composeRule.waitForIdle()
        assertEquals(1, offlineStore.size)
    }

    @Test
    fun viewerHostResolvesPersistedStudioTextureAndReadsDiskPngBytesDirectlyOnPromotion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val (entry, _) = try {
            LocalTextureBitmapHelper.registerBitmap(
                registry = host.studioLocalAssetStore,
                bitmap = bmp,
                displayName = "Studio Brick",
            )
        } finally {
            bmp.recycle()
        }

        try {
            // Trim RAM cache aggressively so the texture is cold on disk.
            val _ = host.studioLocalAssetStore.trimMemory(aggressive = true)
            assertEquals(0, host.studioLocalAssetStore.residentEntryCount)
            assertTrue(host.studioLocalAssetStore.pngFileFor(entry.id).isFile)

            // ViewerHost promotes directly from StudioLocalAssetStore and reads stored PNG bytes.
            assertTrue(host.promoteLocalTextureToUpload(entry.id))
            val pending = host.pendingInboundUpload.value as? PendingInboundUpload.LocalTexturePromotion
            assertNotNull(pending)
            assertEquals(entry.id, pending!!.localTextureId)
            assertEquals("Studio Brick", pending.displayName)

            val diskBytes = host.studioLocalAssetStore.pngFileFor(entry.id).readBytes()
            val promotedBytes = host.readLocalTexturePngBytes(entry.id)
            assertNotNull(promotedBytes)
            assertArrayEquals(diskBytes, promotedBytes)

            // localTextureResolver lazily re-hydrates the cold disk texture for Filament.
            val resolved = host.resolveLocalTextureData(entry.id)
            assertNotNull(resolved)
            assertEquals(16, resolved!!.width)
            assertEquals(16, resolved.height)
            assertTrue(resolved.levels.isNotEmpty())
        } finally {
            host.removeLocalTexture(entry.id)
        }
    }

    @Test
    fun localTexturePickerSheetLazilyLoadsUnloadedStudioLocalAssetStoreOnOpen() {
        val projectDir = tempFolder.newFolder("lazy_picker_project")
        val seedStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
            pngCodec = AndroidLocalTexturePngCodec,
        )
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val (seededEntry, _) = try {
            LocalTextureBitmapHelper.registerBitmap(
                registry = seedStore,
                bitmap = bmp,
                displayName = "Lazy Loaded Stone",
            )
        } finally {
            bmp.recycle()
        }

        // Construct an unloaded store (autoLoad = false) simulating cold start.
        val lazyStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = projectDir,
            deviceTier = DeviceTier.STANDARD,
            pngCodec = AndroidLocalTexturePngCodec,
            autoLoad = false,
        )
        assertTrue(!lazyStore.isLoaded)
        assertEquals(0, lazyStore.size)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalTexturePickerSheet(
                    textureStore = lazyStore,
                    onApplyLocalTexture = { true },
                    onPromoteToUpload = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) { lazyStore.isLoaded && lazyStore.size == 1 }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_texture_entry_${seededEntry.id}").assertIsDisplayed()
    }

    @Test
    fun clearSessionLocalTextureBindingsEvictsBomSyntheticUuidFromSharedRenderPoolAndPreservesStudioStore() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val studioBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val (studioEntry, _) = try {
            LocalTextureBitmapHelper.registerBitmap(
                registry = host.studioLocalAssetStore,
                bitmap = studioBmp,
                displayName = "Studio Brick",
            )
        } finally {
            studioBmp.recycle()
        }
        val bomBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val (bomEntry, _) = try {
            LocalTextureBitmapHelper.registerBitmap(
                registry = host.session.localTextures,
                bitmap = bomBmp,
                displayName = "Session BoM Tattoo",
            )
        } finally {
            bomBmp.recycle()
        }

        try {
            val resolved = host.resolveLocalTextureData(bomEntry.id)
            assertNotNull(resolved)
            val _ = host.sharedRenderPool.putTexture(bomEntry.id, resolved!!)
            assertNotNull(host.sharedRenderPool.peekTexture(bomEntry.id))

            assertTrue(host.applyLocalBomOverride(AvatarTextureSlots.HEAD_BAKED, bomEntry.id))
            assertEquals(bomEntry.id, host.session.localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))

            val revBefore = host.session.scene.appearanceRevision.value
            host.clearSessionLocalTextureBindings()

            assertNull(host.session.localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
            assertTrue(host.session.localTextures.activeBomBindings.value.isEmpty())
            assertTrue(host.session.scene.appearanceRevision.value > revBefore)
            assertNull(host.sharedRenderPool.peekTexture(bomEntry.id))
            assertNotNull(host.studioLocalAssetStore.get(studioEntry.id))
            assertTrue(host.studioLocalAssetStore.pngFileFor(studioEntry.id).isFile)
        } finally {
            host.removeLocalTexture(bomEntry.id)
            host.removeLocalTexture(studioEntry.id)
        }
    }

    @Test
    fun diskQuotaEvictionRestoresBoundPrimFacesAndClearsSharedRenderPool() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val store = host.studioLocalAssetStore
        val savedMaxDim = store.maxDimension
        val savedMaxEntries = store.maxEntries
        val savedMaxTotalBytes = store.maxTotalBytes
        val savedMaxDiskEntries = store.maxDiskEntries
        val savedMaxDiskBytes = store.maxDiskBytes

        val registeredIds = ArrayList<UUID>()
        val primLocalId = 90210L
        val originalServerTex = UUID.randomUUID()
        try {
            // Tighten disk quota to 1 entry so registering a second texture evicts the first from disk.
            val _ = store.updateBudget(
                maxDimension = savedMaxDim,
                maxEntries = savedMaxEntries,
                maxTotalBytes = savedMaxTotalBytes,
                maxDiskEntries = 1,
                maxDiskBytes = savedMaxDiskBytes,
            )

            val firstBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            val (firstEntry, _) = try {
                LocalTextureBitmapHelper.registerBitmap(
                    registry = store,
                    bitmap = firstBmp,
                    displayName = "Evicted Wall",
                )
            } finally {
                firstBmp.recycle()
            }
            val _ = registeredIds.add(firstEntry.id)

            // Seed a prim face bound to firstEntry and populate sharedRenderPool with its TextureData.
            host.session.scene.putForTest(
                SimObject(
                    localId = primLocalId,
                    fullId = UUID.randomUUID(),
                    parentId = 0L,
                    position = Vec3(128f, 128f, 25f),
                    scale = Vec3(1f, 1f, 1f),
                    textures = TextureEntry(
                        default = FaceAppearance(originalServerTex, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            )
            assertTrue(host.session.applyLocalTextureOverride(primLocalId, 0, firstEntry.id))
            assertEquals(firstEntry.id, host.session.scene.get(primLocalId)?.textures?.face(0)?.textureId)
            val _ = host.sharedRenderPool.putTexture(firstEntry.id, firstEntry.textureData)
            assertNotNull(host.sharedRenderPool.peekTexture(firstEntry.id))

            // Registering a second texture exceeds maxDiskEntries = 1, evicting firstEntry from disk.
            val secondBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            val (secondEntry, _) = try {
                LocalTextureBitmapHelper.registerBitmap(
                    registry = store,
                    bitmap = secondBmp,
                    displayName = "Replacement Wall",
                )
            } finally {
                secondBmp.recycle()
            }
            val _ = registeredIds.add(secondEntry.id)

            assertFalse(store.contains(firstEntry.id))
            assertFalse(store.pngFileFor(firstEntry.id).exists())
            assertNull(
                "Face binding for disk-evicted texture must be cleared",
                host.session.localTextures.bindingForFace(primLocalId, 0),
            )
            assertEquals(
                "Bound prim face must be restored to its original server texture UUID",
                originalServerTex,
                host.session.scene.get(primLocalId)?.textures?.face(0)?.textureId,
            )
            assertNull(
                "Disk-evicted texture must be removed from SharedRenderResourcePool",
                host.sharedRenderPool.peekTexture(firstEntry.id),
            )
        } finally {
            for (id in registeredIds) {
                host.removeLocalTexture(id)
            }
            val _ = store.updateBudget(
                maxDimension = savedMaxDim,
                maxEntries = savedMaxEntries,
                maxTotalBytes = savedMaxTotalBytes,
                maxDiskEntries = savedMaxDiskEntries,
                maxDiskBytes = savedMaxDiskBytes,
            )
        }
    }

    @Test
    fun clearSessionLocalTextureBindingsEvictsBomSyntheticUuidFromSharedRenderPoolAndPreservesStudioStore() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val studioBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val (studioEntry, _) = try {
            LocalTextureBitmapHelper.registerBitmap(
                registry = host.studioLocalAssetStore,
                bitmap = studioBmp,
                displayName = "Studio Brick",
            )
        } finally {
            studioBmp.recycle()
        }
        val bomBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val (bomEntry, _) = try {
            LocalTextureBitmapHelper.registerBitmap(
                registry = host.session.localTextures,
                bitmap = bomBmp,
                displayName = "Session BoM Tattoo",
            )
        } finally {
            bomBmp.recycle()
        }

        try {
            val resolved = host.resolveLocalTextureData(bomEntry.id)
            assertNotNull(resolved)
            val _ = host.sharedRenderPool.putTexture(bomEntry.id, resolved!!)
            assertNotNull(host.sharedRenderPool.peekTexture(bomEntry.id))

            assertTrue(host.applyLocalBomOverride(AvatarTextureSlots.HEAD_BAKED, bomEntry.id))
            assertEquals(bomEntry.id, host.session.localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))

            val revBefore = host.session.scene.appearanceRevision.value
            host.clearSessionLocalTextureBindings()

            assertNull(host.session.localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
            assertTrue(host.session.localTextures.activeBomBindings.value.isEmpty())
            assertTrue(host.session.scene.appearanceRevision.value > revBefore)
            assertNull(host.sharedRenderPool.peekTexture(bomEntry.id))
            assertNotNull(host.studioLocalAssetStore.get(studioEntry.id))
            assertTrue(host.studioLocalAssetStore.pngFileFor(studioEntry.id).isFile)
        } finally {
            host.removeLocalTexture(bomEntry.id)
            host.removeLocalTexture(studioEntry.id)
        }
    }
}
