package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class LocalTextureSketchpadComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun localTexturePickerLaunchesSketchpadAndPromotesToUploadStudio() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        val promotedId = AtomicReference<UUID?>(null)
        val appliedId = AtomicReference<UUID?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalTexturePickerSheet(
                    host = host,
                    onApplyLocalTexture = { entry ->
                        appliedId.set(entry.id)
                        true
                    },
                    onPromoteToUpload = { id -> promotedId.set(id) },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("local_texture_sketchpad_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        // Sketchpad dialog should now be visible with UV overlay chips and Promote button.
        composeRule.onNodeWithTag("sketchpad_dialog_root").assertIsDisplayed()
        composeRule.onNodeWithTag("sketchpad_uv_head").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("sketchpad_uv_upper").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("sketchpad_uv_lower").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("sketchpad_eraser_toggle").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("sketchpad_eraser_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Wait for initial async registration and flush to finish so Promote is enabled.
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            host.session.localTextures.activeEntries.value.isNotEmpty()
        }
        composeRule.waitForIdle()
        var lastError: Throwable? = null
        val promoteEnabled = runCatching {
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                try {
                    composeRule.onNodeWithTag("sketchpad_promote_btn").assertIsEnabled()
                    true
                } catch (t: Throwable) {
                    lastError = t
                    false
                }
            }
            true
        }.getOrDefault(false)
        if (!promoteEnabled) {
            throw AssertionError(
                "sketchpad_promote_btn was not enabled (entries=${host.session.localTextures.activeEntries.value.size}, appliedId=${appliedId.get()}): ${lastError?.message}",
                lastError,
            )
        }
        composeRule.waitForIdle()

        assertTrue(
            "Sketchpad must register a local texture entry",
            host.session.localTextures.activeEntries.value.isNotEmpty(),
        )
        val entry = host.session.localTextures.activeEntries.value.first()
        assertTrue(LocalTextureRegistry.isLocalTextureId(entry.id))
        assertEquals(entry.id, appliedId.get())

        composeRule.onNodeWithTag("sketchpad_promote_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("Promote button must pass synthetic ID to onPromoteToUpload", entry.id, promotedId.get())
        val _ = host.session.localTextures.clear()
    }

    @Test
    fun bomLayerManagerShowsSketchpadActionAndLivePreviewBadgeWithClear() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.MAGENTA)
        val extracted = LocalTextureBitmapHelper.extractRgbaBottomUp(bmp)
        val png = LocalTextureBitmapHelper.encodeBitmapToPngBytes(bmp)
        bmp.recycle()

        val (entry, _) = host.session.localTextures.register(
            displayName = "Upper Tattoo Preview",
            width = extracted.width,
            height = extracted.height,
            rgbaBottomUp = extracted.rgbaBottomUp,
            hasAlpha = extracted.hasAlpha,
            pngBytes = png,
        )
        assertTrue(host.applyLocalBomOverride(AvatarTextureSlots.UPPER_BAKED, entry.id))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BomLayerManagerTab(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bom_open_sketchpad_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Select the Upper channel chip to inspect the active local BoM preview.
        composeRule.onNodeWithTag("bom_channel_${AvatarTextureSlots.UPPER_BAKED}")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bom_channel_local_preview_badge")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("bom_channel_clear_preview_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertNull(
            "Clear Preview must remove the client-only BoM override",
            host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
        )
        val _ = host.session.localTextures.clear()
    }

    @Test
    fun hostHotReloadLocalTextureUpdatesInPlaceWithoutMintingNewUuid() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        val bmp1 = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        bmp1.eraseColor(Color.BLUE)
        val ext1 = LocalTextureBitmapHelper.extractRgbaBottomUp(bmp1)
        val png1 = LocalTextureBitmapHelper.encodeBitmapToPngBytes(bmp1)
        bmp1.recycle()

        val (initial, _) = host.session.localTextures.register(
            displayName = "Hot Reload Test",
            width = ext1.width,
            height = ext1.height,
            rgbaBottomUp = ext1.rgbaBottomUp,
            hasAlpha = ext1.hasAlpha,
            pngBytes = png1,
        )
        assertTrue(host.applyLocalBomOverride(AvatarTextureSlots.HEAD_BAKED, initial.id))
        val appearanceBefore = host.session.scene.appearanceRevision.value
        val structuralBefore = host.session.scene.structuralVersion
        val versionBefore = host.session.scene.version

        val bmp2 = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        bmp2.eraseColor(Color.GREEN)
        val ext2 = LocalTextureBitmapHelper.extractRgbaBottomUp(bmp2)
        val png2 = LocalTextureBitmapHelper.encodeBitmapToPngBytes(bmp2)
        bmp2.recycle()

        val updated = host.hotReloadLocalTexture(
            localTextureId = initial.id,
            width = ext2.width,
            height = ext2.height,
            rgbaBottomUp = ext2.rgbaBottomUp,
            hasAlpha = ext2.hasAlpha,
            pngBytes = png2,
        )
        assertNotNull(updated)
        assertEquals(initial.id, updated!!.id)
        assertEquals(1L, updated.contentVersion)
        assertEquals(1, host.session.localTextures.activeEntries.value.size)
        assertTrue(host.session.scene.appearanceRevision.value > appearanceBefore)
        assertTrue(host.session.scene.structuralVersion > structuralBefore)
        assertTrue(host.session.scene.version > versionBefore)

        val _ = host.session.localTextures.clear()
    }

    @Test
    fun sketchpadClearIsDisabledWhenEmptyAndUndoableViaBannerAndToolbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        val hotReloadCalls = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalTextureSketchpadDialog(
                    host = host,
                    displayName = "Clear Undo Test",
                    onBoundLocalTexture = {},
                    onPromoteToUpload = {},
                    onDismiss = {},
                    hotReloadLocalTexture = { id, width, height, rgba, hasAlpha, png ->
                        val _ = hotReloadCalls.incrementAndGet()
                        host.hotReloadLocalTexture(
                            localTextureId = id,
                            width = width,
                            height = height,
                            rgbaBottomUp = rgba,
                            hasAlpha = hasAlpha,
                            pngBytes = png,
                        )
                    },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            host.session.localTextures.activeEntries.value.isNotEmpty()
        }
        composeRule.waitForIdle()

        // Empty canvas disables Clear and Undo, and does not show the clear undo banner.
        composeRule.onNodeWithTag("sketchpad_clear_btn").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithTag("sketchpad_undo_btn").assertIsDisplayed().assertIsNotEnabled()
        assertEquals(0, composeRule.onAllNodesWithTag("sketchpad_clear_undo_banner").fetchSemanticsNodes().size)

        // Draw a stroke on the canvas.
        composeRule.onNodeWithTag("sketchpad_canvas").performTouchInput {
            down(center)
            advanceEventTime(32L)
            moveTo(Offset(center.x + 24f, center.y))
            advanceEventTime(32L)
            up()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sketchpad_clear_btn").assertIsEnabled()
        composeRule.onNodeWithTag("sketchpad_undo_btn").assertIsEnabled()
        composeRule.waitUntil(timeoutMillis = 10_000L) { hotReloadCalls.get() >= 1 }
        composeRule.waitForIdle()

        // Clear the canvas: Clear becomes disabled, Undo stays enabled, and inline banner appears.
        val reloadsBeforeClear = hotReloadCalls.get()
        composeRule.onNodeWithTag("sketchpad_clear_btn").performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 10_000L) { hotReloadCalls.get() > reloadsBeforeClear }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("sketchpad_clear_btn").assertIsNotEnabled()
        composeRule.onNodeWithTag("sketchpad_undo_btn").assertIsEnabled()
        composeRule.onNodeWithTag("sketchpad_clear_undo_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("sketchpad_clear_undo_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)

        // Tap Undo on the inline banner: restores strokes, dismisses banner, and triggers hot-reload.
        val reloadsBeforeBannerUndo = hotReloadCalls.get()
        composeRule.onNodeWithTag("sketchpad_clear_undo_btn").performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 10_000L) { hotReloadCalls.get() > reloadsBeforeBannerUndo }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("sketchpad_clear_undo_banner").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("sketchpad_clear_btn").assertIsEnabled()
        composeRule.onNodeWithTag("sketchpad_redo_btn").assertIsEnabled()

        // Tap Redo: re-clears canvas and triggers hot-reload.
        val reloadsBeforeRedo = hotReloadCalls.get()
        composeRule.onNodeWithTag("sketchpad_redo_btn").performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 10_000L) { hotReloadCalls.get() > reloadsBeforeRedo }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("sketchpad_clear_btn").assertIsNotEnabled()
        composeRule.onNodeWithTag("sketchpad_undo_btn").assertIsEnabled()

        // Tap toolbar Undo: restores strokes again.
        val reloadsBeforeToolbarUndo = hotReloadCalls.get()
        composeRule.onNodeWithTag("sketchpad_undo_btn").performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 10_000L) { hotReloadCalls.get() > reloadsBeforeToolbarUndo }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("sketchpad_clear_btn").assertIsEnabled()

        // Clear again and start a new stroke: banner auto-dismisses.
        composeRule.onNodeWithTag("sketchpad_clear_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sketchpad_clear_undo_banner").assertIsDisplayed()

        composeRule.onNodeWithTag("sketchpad_canvas").performTouchInput {
            down(Offset(width * 0.2f, height * 0.5f))
            moveTo(Offset(width * 0.6f, height * 0.5f))
            up()
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("sketchpad_clear_undo_banner").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("sketchpad_clear_btn").assertIsEnabled()
        val _ = host.session.localTextures.clear()
    }

    @Test
    fun sketchpadInitialRegistrationFailureShowsAssertiveErrorAndRecoversOnRetry() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        val registerAttempts = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalTextureSketchpadDialog(
                    host = host,
                    displayName = "Registration Recovery Test",
                    onBoundLocalTexture = {},
                    onPromoteToUpload = {},
                    onDismiss = {},
                    registerLocalTexture = { name, width, height, rgba, hasAlpha, png ->
                        if (registerAttempts.incrementAndGet() == 1) {
                            throw IllegalStateException("Simulated initial registration failure")
                        }
                        host.session.localTextures.register(
                            displayName = name,
                            width = width,
                            height = height,
                            rgbaBottomUp = rgba,
                            hasAlpha = hasAlpha,
                            pngBytes = png,
                        )
                    },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("sketchpad_reload_error_banner").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("sketchpad_dialog_root").assertIsDisplayed()
        composeRule.onNodeWithTag("sketchpad_reload_error_text")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        composeRule.onNodeWithTag("sketchpad_reload_retry_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            host.session.localTextures.activeEntries.value.isNotEmpty() &&
                composeRule.onAllNodesWithTag("sketchpad_reload_error_banner").fetchSemanticsNodes().isEmpty()
        }
        assertEquals(2, registerAttempts.get())
        val _ = host.session.localTextures.clear()
    }

    @Test
    fun sketchpadExtractionAndHotReloadFailuresShowErrorAndRecoverOnRetry() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        val failExtract = AtomicBoolean(true)
        val failReload = AtomicBoolean(true)
        val extractAttempts = AtomicInteger(0)
        val reloadAttempts = AtomicInteger(0)
        val reloadSuccesses = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalTextureSketchpadDialog(
                    host = host,
                    displayName = "Hot Reload Recovery Test",
                    onBoundLocalTexture = {},
                    onPromoteToUpload = {},
                    onDismiss = {},
                    extractRgbaBottomUp = { bitmap, maxDim ->
                        val _ = extractAttempts.incrementAndGet()
                        if (failExtract.get()) {
                            throw OutOfMemoryError("Simulated bitmap extraction OOM")
                        }
                        LocalTextureBitmapHelper.extractRgbaBottomUp(bitmap = bitmap, maxDimension = maxDim)
                    },
                    hotReloadLocalTexture = { id, width, height, rgba, hasAlpha, png ->
                        val _ = reloadAttempts.incrementAndGet()
                        if (failReload.get()) {
                            throw IllegalStateException("Simulated hot-reload failure")
                        }
                        val updated = host.hotReloadLocalTexture(
                            localTextureId = id,
                            width = width,
                            height = height,
                            rgbaBottomUp = rgba,
                            hasAlpha = hasAlpha,
                            pngBytes = png,
                        )
                        if (updated != null) {
                            val _ = reloadSuccesses.incrementAndGet()
                        }
                        updated
                    },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            host.session.localTextures.activeEntries.value.isNotEmpty()
        }
        composeRule.waitForIdle()

        // First stroke fails during extractRgbaBottomUp; dialog stays open and preserves strokes.
        composeRule.onNodeWithTag("sketchpad_canvas").performTouchInput {
            down(center)
            advanceEventTime(32L)
            moveTo(Offset(center.x + 24f, center.y))
            advanceEventTime(32L)
            up()
        }
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("sketchpad_reload_error_banner").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("sketchpad_clear_btn").assertIsEnabled()
        composeRule.onNodeWithTag("sketchpad_reload_error_text")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))

        // First Retry succeeds at extraction but fails at hotReloadLocalTexture.
        failExtract.set(false)
        composeRule.onNodeWithTag("sketchpad_reload_retry_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 10_000L) { reloadAttempts.get() >= 1 }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("sketchpad_reload_error_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("sketchpad_clear_btn").assertIsEnabled()

        // Second Retry succeeds and clears the error banner.
        failReload.set(false)
        composeRule.onNodeWithTag("sketchpad_reload_retry_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            reloadSuccesses.get() == 1 &&
                composeRule.onAllNodesWithTag("sketchpad_reload_error_banner").fetchSemanticsNodes().isEmpty()
        }
        assertTrue(extractAttempts.get() >= 3)
        assertTrue(reloadAttempts.get() >= 2)
        val _ = host.session.localTextures.clear()
    }
}
