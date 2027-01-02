package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.min
import app.linkpoint.feature.buildstudio.R as FeatureBuildStudioR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalTextureSketchpadComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun hostCompleteLocalTexturePromotionOnBomOnlyTextureBumpsAppearanceRevision() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.MAGENTA)
        val ext = LocalTextureBitmapHelper.extractRgbaBottomUp(bmp)
        val png = LocalTextureBitmapHelper.encodeBitmapToPngBytes(bmp)
        bmp.recycle()

        val (entry, _) = host.session.localTextures.register(
            displayName = "BoM Only Promotion",
            width = ext.width,
            height = ext.height,
            rgbaBottomUp = ext.rgbaBottomUp,
            hasAlpha = ext.hasAlpha,
            pngBytes = png,
        )
        assertTrue(host.applyLocalBomOverride(AvatarTextureSlots.HEAD_BAKED, entry.id))
        val appearanceBefore = host.session.scene.appearanceRevision.value
        val structuralBefore = host.session.scene.structuralVersion
        val versionBefore = host.session.scene.version

        val dispatch = host.completeLocalTexturePromotion(entry.id, UUID.randomUUID())
        assertEquals(0, dispatch.boundPrims)
        assertEquals(0, dispatch.dispatchedPrims)
        assertFalse(dispatch.shouldClaimPromoted)
        assertNull(host.session.localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
        assertEquals(appearanceBefore + 1L, host.session.scene.appearanceRevision.value)
        assertEquals(structuralBefore + 1L, host.session.scene.structuralVersion)
        assertEquals(versionBefore + 1L, host.session.scene.version)

        val _ = host.session.localTextures.clear()
    }

    @Test
    fun hostHotReloadLocalTextureEvictingAnotherBomTextureBumpsAppearanceRevision() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()
        val originalMaxDim = host.session.localTextures.maxDimension
        val originalMaxEntries = host.session.localTextures.maxEntries
        val originalMaxBytes = host.session.localTextures.maxTotalBytes
        try {
            val _ = host.session.localTextures.updateBudget(
                maxDimension = 256,
                maxEntries = 4,
                maxTotalBytes = 12L * 1024L,
            )

            val bmpSmall = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            bmpSmall.eraseColor(Color.RED)
            val extSmall = LocalTextureBitmapHelper.extractRgbaBottomUp(bmpSmall)
            bmpSmall.recycle()

            val (bomEntry, _) = host.session.localTextures.register(
                displayName = "Evicted BoM",
                width = extSmall.width,
                height = extSmall.height,
                rgbaBottomUp = extSmall.rgbaBottomUp,
                hasAlpha = extSmall.hasAlpha,
            )
            assertTrue(host.applyLocalBomOverride(AvatarTextureSlots.UPPER_BAKED, bomEntry.id))

            val (growingEntry, _) = host.session.localTextures.register(
                displayName = "Growing Prim",
                width = extSmall.width,
                height = extSmall.height,
                rgbaBottomUp = extSmall.rgbaBottomUp,
                hasAlpha = extSmall.hasAlpha,
            )

            val bmpLarge = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            bmpLarge.eraseColor(Color.CYAN)
            val extLarge = LocalTextureBitmapHelper.extractRgbaBottomUp(bmpLarge)
            bmpLarge.recycle()

            val appearanceBefore = host.session.scene.appearanceRevision.value
            val structuralBefore = host.session.scene.structuralVersion
            val versionBefore = host.session.scene.version

            val updated = host.hotReloadLocalTexture(
                localTextureId = growingEntry.id,
                width = extLarge.width,
                height = extLarge.height,
                rgbaBottomUp = extLarge.rgbaBottomUp,
                hasAlpha = extLarge.hasAlpha,
            )
            assertNotNull(updated)
            assertNull(host.session.localTextures.get(bomEntry.id))
            assertNull(host.session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
            assertEquals(appearanceBefore + 1L, host.session.scene.appearanceRevision.value)
            assertEquals(structuralBefore + 1L, host.session.scene.structuralVersion)
            assertEquals(versionBefore + 1L, host.session.scene.version)
        } finally {
            val _ = host.session.localTextures.clear()
            val _ = host.session.localTextures.updateBudget(
                maxDimension = originalMaxDim,
                maxEntries = originalMaxEntries,
                maxTotalBytes = originalMaxBytes,
            )
        }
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

    @Test
    fun sketchpadSlidersExposeAccessibleDescriptionsAndUpdateState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalTextureSketchpadDialog(
                    host = host,
                    displayName = "Slider Semantics Test",
                    onBoundLocalTexture = {},
                    onPromoteToUpload = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val sizeLabel = app.getString(R.string.sketchpad_brush_size_label)
        val opacityLabel = app.getString(R.string.sketchpad_opacity_label)

        composeRule.onNodeWithTag("sketchpad_size_slider")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(sizeLabel)))
            .assert(
                SemanticsMatcher("stateDescription ends with px") { node ->
                    node.config.getOrNull(SemanticsProperties.StateDescription)?.endsWith("px") == true
                },
            )
            .performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
                val _ = setProgress(24f)
            }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("sketchpad_size_slider")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(R.string.sketchpad_brush_size_value, 24),
                ),
            )

        composeRule.onNodeWithTag("sketchpad_opacity_slider")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(opacityLabel)))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "100%"))
            .performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
                val _ = setProgress(0.5f)
            }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("sketchpad_opacity_slider")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "50%"))

        val _ = host.session.localTextures.clear()
    }

    @Test
    fun sketchpadColorSwatchesExposeRadioSemanticsLocalizedNamesAndEraserSync() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalTextureSketchpadDialog(
                    host = host,
                    displayName = "Swatch Semantics Test",
                    onBoundLocalTexture = {},
                    onPromoteToUpload = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val expectedColorNameRes = listOf(
            R.string.sketchpad_color_jet_black,
            R.string.sketchpad_color_pure_white,
            R.string.sketchpad_color_crimson_red,
            R.string.sketchpad_color_warm_terracotta,
            R.string.sketchpad_color_gold,
            R.string.sketchpad_color_teal,
            R.string.sketchpad_color_cobalt_blue,
            R.string.sketchpad_color_violet,
            R.string.sketchpad_color_rose_pink,
            R.string.sketchpad_color_bronze_brown,
        )

        expectedColorNameRes.forEachIndexed { index, nameRes ->
            val expectedCd = app.getString(R.string.sketchpad_color_swatch_cd, app.getString(nameRes))
            composeRule.onNodeWithTag("sketchpad_color_$index")
                .performScrollTo()
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(expectedCd)))
        }

        // First swatch is initially selected.
        composeRule.onNodeWithTag("sketchpad_color_0").assertIsSelected()
        composeRule.onNodeWithTag("sketchpad_color_2").assertIsNotSelected()

        // Selecting another swatch moves radio selection.
        composeRule.onNodeWithTag("sketchpad_color_2").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sketchpad_color_0").assertIsNotSelected()
        composeRule.onNodeWithTag("sketchpad_color_2").assertIsSelected()

        // Enabling eraser clears swatch selection across all swatches.
        composeRule.onNodeWithTag("sketchpad_eraser_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        for (index in expectedColorNameRes.indices) {
            composeRule.onNodeWithTag("sketchpad_color_$index").assertIsNotSelected()
        }

        // Tapping a swatch exits eraser mode and selects that swatch.
        composeRule.onNodeWithTag("sketchpad_color_5").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sketchpad_color_5").assertIsSelected()
        composeRule.onNodeWithTag("sketchpad_canvas")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(
                        R.string.sketchpad_canvas_state,
                        100,
                        app.getString(R.string.sketchpad_tool_brush),
                    ),
                ),
            )

        val _ = host.session.localTextures.clear()
    }

    @Test
    fun sketchpadZoomButtonsStepAndClampScaleAndSyncCanvasSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalTextureSketchpadDialog(
                    host = host,
                    displayName = "Zoom Controls Test",
                    onBoundLocalTexture = {},
                    onPromoteToUpload = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val brushLabel = app.getString(R.string.sketchpad_tool_brush)
        val eraserLabel = app.getString(R.string.sketchpad_tool_eraser)

        composeRule.onNodeWithTag("sketchpad_zoom_out_btn")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
        composeRule.onNodeWithTag("sketchpad_zoom_in_btn")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()

        composeRule.onNodeWithTag("sketchpad_canvas")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ContentDescription,
                    listOf(app.getString(R.string.sketchpad_canvas_cd)),
                ),
            )
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(R.string.sketchpad_canvas_state, 100, brushLabel),
                ),
            )

        // Zoom out once from 100% clamps to 75% and disables Zoom Out.
        composeRule.onNodeWithTag("sketchpad_zoom_out_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sketchpad_zoom_out_btn").assertIsNotEnabled()
        composeRule.onNodeWithTag("sketchpad_zoom_in_btn").assertIsEnabled()
        composeRule.onNodeWithTag("sketchpad_canvas")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(R.string.sketchpad_canvas_state, 75, brushLabel),
                ),
            )

        // Reset View restores 100% and re-enables Zoom Out.
        composeRule.onNodeWithTag("sketchpad_reset_view_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sketchpad_zoom_out_btn").assertIsEnabled()
        composeRule.onNodeWithTag("sketchpad_canvas")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(R.string.sketchpad_canvas_state, 100, brushLabel),
                ),
            )

        // Zoom in to max bound (600%) disables Zoom In.
        repeat(10) {
            composeRule.onNodeWithTag("sketchpad_zoom_in_btn").performClick()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sketchpad_zoom_in_btn").assertIsNotEnabled()
        composeRule.onNodeWithTag("sketchpad_zoom_out_btn").assertIsEnabled()
        composeRule.onNodeWithTag("sketchpad_canvas")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(R.string.sketchpad_canvas_state, 600, brushLabel),
                ),
            )

        // Switching to Eraser reflects active tool in canvas stateDescription.
        composeRule.onNodeWithTag("sketchpad_eraser_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sketchpad_canvas")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(R.string.sketchpad_canvas_state, 600, eraserLabel),
                ),
            )

        // Reset View restores 100% zoom and re-enables Zoom In while keeping active tool.
        composeRule.onNodeWithTag("sketchpad_reset_view_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sketchpad_zoom_in_btn").assertIsEnabled()
        composeRule.onNodeWithTag("sketchpad_zoom_out_btn").assertIsEnabled()
        composeRule.onNodeWithTag("sketchpad_canvas")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(R.string.sketchpad_canvas_state, 100, eraserLabel),
                ),
            )

        val _ = host.session.localTextures.clear()
    }

    @Test
    fun sketchpadToolbarAndSlidersReflowWithoutClippingAtNarrowWidthAndLargeFont() {
        RuntimeEnvironment.setQualifiers("w320dp-h800dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LocalTextureSketchpadDialog(
                        host = host,
                        displayName = "Narrow Reflow Test",
                        onBoundLocalTexture = {},
                        onPromoteToUpload = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("sketchpad_dialog_root").getBoundsInRoot()
        val maxRight = rootBounds.right + 1.dp

        val toolbarTags = listOf(
            "sketchpad_eraser_toggle",
            "sketchpad_undo_btn",
            "sketchpad_redo_btn",
            "sketchpad_clear_btn",
            "sketchpad_zoom_out_btn",
            "sketchpad_zoom_in_btn",
            "sketchpad_reset_view_btn",
        )
        val toolbarTops = mutableSetOf<Int>()
        for (tag in toolbarTags) {
            val bounds = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
                .getBoundsInRoot()
            toolbarTops += bounds.top.value.toInt()
            assertTrue(
                "$tag right (${bounds.right}) must fit within dialog root ($maxRight)",
                bounds.right <= maxRight,
            )
            assertTrue(
                "$tag left (${bounds.left}) must stay inside dialog root (${rootBounds.left})",
                bounds.left >= rootBounds.left - 1.dp,
            )
        }
        assertTrue(
            "Expected toolbar controls to wrap onto multiple rows at w320dp and 200% font scale, tops=$toolbarTops",
            toolbarTops.size >= 2,
        )

        for (labelRes in listOf(R.string.sketchpad_brush_size_label, R.string.sketchpad_opacity_label)) {
            val labelText = app.getString(labelRes)
            val bounds = composeRule.onNodeWithText(labelText)
                .performScrollTo()
                .assertIsDisplayed()
                .getBoundsInRoot()
            assertTrue(
                "Slider label '$labelText' right (${bounds.right}) must fit within dialog root ($maxRight)",
                bounds.right <= maxRight,
            )
            assertTrue(
                "Slider label '$labelText' left (${bounds.left}) must stay inside dialog root (${rootBounds.left})",
                bounds.left >= rootBounds.left - 1.dp,
            )
        }

        for (sliderTag in listOf("sketchpad_size_slider", "sketchpad_opacity_slider")) {
            composeRule.onNodeWithTag(sliderTag)
                .performScrollTo()
                .assertIsDisplayed()
                .assertWidthIsAtLeast(120.dp)
        }

        val _ = host.session.localTextures.clear()
    }

    @Test
    fun sketchpadCoalescesConcurrentHotReloadsAndTrimsMemoryOnCreativeToolTrimEvent() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        val copyAllocations = AtomicInteger(0)
        val firstFlushStarted = CountDownLatch(1)
        val allowFirstFlushFinish = CountDownLatch(1)
        val reloadCalls = AtomicInteger(0)
        val strokeEngine = StylusStrokeEngine(host.deviceTier)
        val throttler = LocalTextureHotReloadThrottler(minIntervalMs = 0L)
        val boundId = AtomicReference<UUID?>(null)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LocalTextureSketchpadDialog(
                        host = host,
                        displayName = "Coalesce & Trim Test",
                        onBoundLocalTexture = { entry -> boundId.set(entry.id) },
                        onPromoteToUpload = {},
                        onDismiss = {},
                        strokeEngine = strokeEngine,
                        hotReloadThrottler = throttler,
                        copySnapshot = { bitmap ->
                            copyAllocations.incrementAndGet()
                            bitmap.copy(Bitmap.Config.ARGB_8888, false)
                        },
                        extractRgbaBottomUp = { bitmap, maxDim ->
                            if (reloadCalls.incrementAndGet() == 1) {
                                firstFlushStarted.countDown()
                                val _ = allowFirstFlushFinish.await(5, TimeUnit.SECONDS)
                            }
                            LocalTextureBitmapHelper.extractRgbaBottomUp(bitmap = bitmap, maxDimension = maxDim)
                        },
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) { boundId.get() != null }

            // Complete stroke 1 so flush #1 blocks in extractRgbaBottomUp while holding reloadMutex.
            composeRule.onNodeWithTag("sketchpad_canvas").performTouchInput {
                down(Offset(width * 0.2f, height * 0.2f))
                moveTo(Offset(width * 0.4f, height * 0.2f))
                up()
            }
            assertTrue("First flush did not start", firstFlushStarted.await(5, TimeUnit.SECONDS))
            assertEquals("Stroke 1 must be committed", 1, strokeEngine.committedStrokes.size)
            assertEquals("Only one snapshot copy should be allocated while flush #1 is in flight", 1, copyAllocations.get())

            // Draw additional strokes while flush #1 is still blocked holding reloadMutex.
            composeRule.onNodeWithTag("sketchpad_canvas").performTouchInput {
                down(Offset(width * 0.2f, height * 0.4f))
                moveTo(Offset(width * 0.5f, height * 0.4f))
                moveTo(Offset(width * 0.7f, height * 0.4f))
                up()
            }
            composeRule.onNodeWithTag("sketchpad_canvas").performTouchInput {
                down(Offset(width * 0.2f, height * 0.6f))
                moveTo(Offset(width * 0.6f, height * 0.6f))
                up()
            }
            composeRule.waitForIdle()
            assertEquals("Strokes drawn while flush #1 is blocked must be committed", 3, strokeEngine.committedStrokes.size)
            assertEquals(
                "Concurrent hot-reload requests while flush holds reloadMutex must coalesce instead of copying",
                1,
                copyAllocations.get(),
            )

            // Release flush #1 and verify exactly one coalesced follow-up flush executes.
            allowFirstFlushFinish.countDown()
            composeRule.waitUntil(timeoutMillis = 5_000L) { reloadCalls.get() == 2 }
            assertEquals("Expected exactly 2 total snapshot copies (initial + single coalesced follow-up)", 2, copyAllocations.get())

            // Undo one stroke so redoStack is populated, then dispatch NORMAL trim.
            composeRule.onNodeWithTag("sketchpad_undo_btn").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("sketchpad_redo_btn").performScrollTo().assertIsEnabled()

            host.trimMemory(MemoryTrimTier.NORMAL)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                !strokeEngine.canRedo &&
                    throttler.currentMinIntervalMs >= LocalTextureHotReloadThrottler.MEMORY_PRESSURE_MIN_INTERVAL_MS
            }
            composeRule.onNodeWithTag("sketchpad_redo_btn").performScrollTo().assertIsNotEnabled()
            assertEquals("Active committed strokes must be preserved across memory trim", 2, strokeEngine.committedStrokes.size)

            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                throttler.currentMinIntervalMs >= LocalTextureHotReloadThrottler.AGGRESSIVE_MEMORY_PRESSURE_MIN_INTERVAL_MS
            }
            assertEquals("Active committed strokes must be preserved across aggressive trim", 2, strokeEngine.committedStrokes.size)
        } finally {
            allowFirstFlushFinish.countDown()
            val _ = host.session.localTextures.clear()
        }
    }

    @Test
    fun closeWaitsForCoalescedLatestStrokeInsteadOfDiscardingIt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()
        val boundId = AtomicReference<UUID?>(null)
        val firstStarted = CountDownLatch(1)
        val allowFirstFinish = CountDownLatch(1)
        val lastSnapshot = AtomicReference<ByteArray?>(null)
        val reloadCalls = AtomicInteger(0)
        val dismissed = AtomicBoolean(false)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LocalTextureSketchpadDialog(
                        host = host,
                        displayName = "Close waits for latest pixels",
                        onBoundLocalTexture = { entry -> boundId.set(entry.id) },
                        onPromoteToUpload = {},
                        onDismiss = { dismissed.set(true) },
                        hotReloadThrottler = LocalTextureHotReloadThrottler(minIntervalMs = 0L),
                        extractRgbaBottomUp = { bitmap, maxDim ->
                            if (reloadCalls.incrementAndGet() == 1) {
                                firstStarted.countDown()
                                assertTrue(allowFirstFinish.await(10L, TimeUnit.SECONDS))
                            }
                            LocalTextureBitmapHelper.extractRgbaBottomUp(bitmap, maxDimension = maxDim).also {
                                lastSnapshot.set(it.rgbaBottomUp)
                            }
                        },
                    )
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) { boundId.get() != null }
            composeRule.onNodeWithTag("sketchpad_canvas").performTouchInput {
                down(Offset(width * 0.2f, height * 0.2f))
                moveTo(Offset(width * 0.4f, height * 0.2f))
                up()
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) { firstStarted.count == 0L }
            composeRule.onNodeWithTag("sketchpad_canvas").performTouchInput {
                down(Offset(width * 0.2f, height * 0.6f))
                moveTo(Offset(width * 0.7f, height * 0.6f))
                up()
            }
            composeRule.onNodeWithTag("sketchpad_close_btn").performClick()
            composeRule.waitForIdle()
            assertFalse("Close must wait while latest edits are pending", dismissed.get())

            allowFirstFinish.countDown()
            composeRule.waitUntil(timeoutMillis = 5_000L) { dismissed.get() }
            assertEquals("Final coalesced snapshot must have flushed before dismissal", 2, reloadCalls.get())
            val registered = requireNotNull(host.session.localTextures.get(requireNotNull(boundId.get())))
            assertTrue(requireNotNull(lastSnapshot.get()).contentEquals(registered.textureData.levels.first()))
        } finally {
            allowFirstFinish.countDown()
            val _ = host.session.localTextures.clear()
        }
    }

    @Test
    fun promoteWaitsForSuccessfulRetryOfDirtyPixels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()
        val boundId = AtomicReference<UUID?>(null)
        val promotedId = AtomicReference<UUID?>(null)
        val failReloads = AtomicBoolean(true)
        val retryStarted = CountDownLatch(1)
        val allowRetryFinish = CountDownLatch(1)
        val latestPixels = AtomicReference<ByteArray?>(null)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LocalTextureSketchpadDialog(
                        host = host,
                        displayName = "Promote waits for retry",
                        onBoundLocalTexture = { boundId.set(it.id) },
                        onPromoteToUpload = { promotedId.set(it) },
                        onDismiss = {},
                        hotReloadLocalTexture = { id, width, height, rgba, hasAlpha, png ->
                            if (failReloads.get()) {
                                null
                            } else {
                                retryStarted.countDown()
                                assertTrue(allowRetryFinish.await(10L, TimeUnit.SECONDS))
                                host.hotReloadLocalTexture(
                                    localTextureId = id,
                                    width = width,
                                    height = height,
                                    rgbaBottomUp = rgba,
                                    hasAlpha = hasAlpha,
                                    pngBytes = png,
                                ).also {
                                    latestPixels.set(rgba)
                                }
                            }
                        },
                    )
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) { boundId.get() != null }
            composeRule.onNodeWithTag("sketchpad_canvas").performTouchInput {
                down(Offset(width * 0.2f, height * 0.2f))
                moveTo(Offset(width * 0.7f, height * 0.2f))
                up()
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("sketchpad_reload_error_banner").assertIsDisplayed()
                    val _ = composeRule.onNodeWithTag("sketchpad_promote_btn").assertIsEnabled()
                    true
                }.getOrDefault(false)
            }
            failReloads.set(false)
            composeRule.onNodeWithTag("sketchpad_promote_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { retryStarted.count == 0L }
            assertNull("Promote must wait for successful final upload of dirty pixels", promotedId.get())

            allowRetryFinish.countDown()
            composeRule.waitUntil(timeoutMillis = 5_000L) { promotedId.get() != null }
            assertEquals(boundId.get(), promotedId.get())
            val registered = requireNotNull(host.session.localTextures.get(requireNotNull(boundId.get())))
            assertTrue(requireNotNull(latestPixels.get()).contentEquals(registered.textureData.levels.first()))
        } finally {
            allowRetryFinish.countDown()
            val _ = host.session.localTextures.clear()
        }
    }

    @Test
    fun sketchpadCanvasRegistersCapSafeSystemGestureExclusionAndClearsOnDiscardConfirmationOrDismiss() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()
        val boundId = AtomicReference<UUID?>(null)
        var showDialog by mutableStateOf(true)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showDialog) {
                        LocalTextureSketchpadDialog(
                            host = host,
                            displayName = "Exclusion Test",
                            onBoundLocalTexture = { boundId.set(it.id) },
                            onPromoteToUpload = {},
                            onDismiss = { showDialog = false },
                            hotReloadLocalTexture = { _, _, _, _, _, _ -> null },
                        )
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) { boundId.get() != null }
            composeRule.waitForIdle()

            val density = composeRule.density.density
            val canvasNode = composeRule.onNodeWithTag("sketchpad_canvas")
            val _ = canvasNode.assertIsDisplayed()
            val canvasBounds = canvasNode.getUnclippedBoundsInRoot()

            val sketchpadDecorView = requireNotNull(ShadowDialog.getLatestDialog()?.window?.decorView) {
                "Expected active LocalTextureSketchpadDialog window"
            }
            val activeRects = collectSystemGestureExclusionRects(sketchpadDecorView)
            assertEquals("Expected one systemGestureExclusion rect for sketchpad_canvas", 1, activeRects.size)
            val activeRect = activeRects.single()
            val canvasHeightPx = (canvasBounds.bottom.value - canvasBounds.top.value) * density
            val expectedHeightPx = min(canvasHeightPx, 200f * density)
            val expectedCenterYPx = ((canvasBounds.top.value + canvasBounds.bottom.value) * 0.5f) * density
            val actualCenterYPx = (activeRect.top + activeRect.bottom) * 0.5f
            assertTrue(
                "Sketchpad exclusion height (${activeRect.height() / density}dp) must stay within 200dp cap",
                activeRect.height() / density <= 200.5f,
            )
            assertTrue(
                "Sketchpad exclusion height (${activeRect.height()}) should match capped height ($expectedHeightPx)",
                abs(activeRect.height() - expectedHeightPx) <= 2f,
            )
            assertTrue(
                "Sketchpad exclusion rect must stay vertically centered (actual=$actualCenterYPx, expected=$expectedCenterYPx)",
                abs(actualCenterYPx - expectedCenterYPx) <= 2f,
            )

            // Draw a dirty stroke whose hot-reload fails, then click Close to open discard confirmation.
            val _ = canvasNode.performTouchInput {
                down(Offset(width * 0.2f, height * 0.2f))
                moveTo(Offset(width * 0.7f, height * 0.2f))
                up()
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("sketchpad_reload_error_banner").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            val _ = composeRule.onNodeWithTag("sketchpad_close_btn").performClick()
            composeRule.waitForIdle()

            // While discard confirmation is active, sketchpad_canvas must clear its exclusion rect.
            val rectsDuringConfirmation = collectSystemGestureExclusionRects(sketchpadDecorView)
            assertTrue(
                "Sketchpad discard confirmation must clear systemGestureExclusion rects, found $rectsDuringConfirmation",
                rectsDuringConfirmation.isEmpty(),
            )

            composeRule.runOnUiThread { showDialog = false }
            composeRule.waitForIdle()
            val rectsAfterDismiss = collectSystemGestureExclusionRects(sketchpadDecorView)
            assertTrue(
                "Dismissed sketchpad dialog must clear systemGestureExclusion rects, found $rectsAfterDismiss",
                rectsAfterDismiss.isEmpty(),
            )
        } finally {
            val _ = host.session.localTextures.clear()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun sketchpadKeypadDpadCaptureDrawsCommitsUndoesAndExitsWithoutDismiss() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()
        val strokeEngine = StylusStrokeEngine(host.deviceTier)
        val throttler = LocalTextureHotReloadThrottler(minIntervalMs = 0L)
        val boundId = AtomicReference<UUID?>(null)
        val reloadCalls = AtomicInteger(0)
        val dismissed = AtomicBoolean(false)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LocalTextureSketchpadDialog(
                        host = host,
                        displayName = "Keypad Draw Test",
                        onBoundLocalTexture = { boundId.set(it.id) },
                        onPromoteToUpload = {},
                        onDismiss = { dismissed.set(true) },
                        strokeEngine = strokeEngine,
                        hotReloadThrottler = throttler,
                        hotReloadLocalTexture = { id, width, height, rgba, hasAlpha, png ->
                            val _ = reloadCalls.incrementAndGet()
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
            composeRule.waitUntil(timeoutMillis = 5_000L) { boundId.get() != null }
            composeRule.waitForIdle()

            // Status copy advertises both touch and D-pad controls.
            composeRule.onNodeWithTag("sketchpad_live_status")
                .performScrollTo()
                .assertTextEquals(app.getString(FeatureBuildStudioR.string.sketchpad_status_finger_fallback, 0))

            val brushLabel = app.getString(R.string.sketchpad_tool_brush)
            val canvas = composeRule.onNodeWithTag("sketchpad_canvas")
            val _ = canvas.performScrollTo().requestFocus()
            composeRule.waitForIdle()
            val _ = canvas.assertIsFocused()
            val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))

            // Enter D-pad capture with DirectionCenter.
            val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
            composeRule.waitForIdle()
            val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))
            val _ = canvas.assert(
                SemanticsMatcher("captured state describes pen up and capture active") { node ->
                    val desc = node.config.getOrNull(SemanticsProperties.StateDescription)
                    desc != null &&
                        desc.contains(app.getString(R.string.sketchpad_canvas_state_pen_up, 100, brushLabel)) &&
                        desc.contains(app.getString(UiComponentsR.string.a11y_dpad_capture_active))
                },
            )

            // Toggle pen down, step cursor right and down, then toggle pen up to commit stroke 1.
            val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
            composeRule.waitForIdle()
            assertTrue("Pressing DirectionCenter in captured Draw mode must start a stroke", strokeEngine.isStrokeInProgress)
            val _ = canvas.assert(
                SemanticsMatcher("captured state describes pen down") { node ->
                    val desc = node.config.getOrNull(SemanticsProperties.StateDescription)
                    desc != null && desc.contains(app.getString(R.string.sketchpad_canvas_state_pen_down, 100, brushLabel))
                },
            )

            val _ = canvas.performKeyInput {
                pressKey(Key.DirectionRight)
                pressKey(Key.DirectionDown)
                pressKey(Key.DirectionCenter)
            }
            composeRule.waitForIdle()
            assertFalse("Second DirectionCenter must end the active keypad stroke", strokeEngine.isStrokeInProgress)
            assertEquals("Expected 1 committed keypad stroke", 1, strokeEngine.committedStrokes.size)
            assertTrue(
                "Committed keypad stroke should include stepped points",
                strokeEngine.committedStrokes.first().points.size >= 2,
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) { reloadCalls.get() >= 1 }
            composeRule.onNodeWithTag("sketchpad_undo_btn").performScrollTo().assertIsEnabled()

            // Start stroke 2 with Spacebar, step left, and exit capture with Back — must commit & flush without dismissing dialog.
            val reloadsBeforeSecond = reloadCalls.get()
            val _ = canvas.performScrollTo().performKeyInput {
                pressKey(Key.Spacebar)
                pressKey(Key.DirectionLeft)
                pressKey(Key.Back)
            }
            composeRule.waitForIdle()
            val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
            assertFalse("Exiting D-pad capture with Back must not dismiss the sketchpad dialog", dismissed.get())
            assertFalse("Exiting D-pad capture must finalize the in-progress stroke", strokeEngine.isStrokeInProgress)
            assertEquals("Stroke 2 must be committed on capture exit", 2, strokeEngine.committedStrokes.size)
            composeRule.waitUntil(timeoutMillis = 5_000L) { reloadCalls.get() > reloadsBeforeSecond }

            // Undo reverts stroke 2 cleanly.
            composeRule.onNodeWithTag("sketchpad_undo_btn").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals("Undo must revert the second keypad stroke", 1, strokeEngine.committedStrokes.size)
        } finally {
            val _ = host.session.localTextures.clear()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun sketchpadKeypadPanModePansZoomedViewWithoutDrawingAndResetsOnResetView() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()
        val strokeEngine = StylusStrokeEngine(host.deviceTier)
        val dismissed = AtomicBoolean(false)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LocalTextureSketchpadDialog(
                        host = host,
                        displayName = "Keypad Pan Test",
                        onBoundLocalTexture = {},
                        onPromoteToUpload = {},
                        onDismiss = { dismissed.set(true) },
                        strokeEngine = strokeEngine,
                    )
                }
            }
            composeRule.waitForIdle()

            val brushLabel = app.getString(R.string.sketchpad_tool_brush)
            composeRule.onNodeWithTag("sketchpad_zoom_in_btn").performClick()
            composeRule.waitForIdle()

            // Switch toolbar to Pan mode.
            composeRule.onNodeWithTag("sketchpad_pan_mode_toggle")
                .assertIsDisplayed()
                .assertIsNotSelected()
                .performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("sketchpad_pan_mode_toggle").assertIsSelected()

            val canvas = composeRule.onNodeWithTag("sketchpad_canvas")
            val _ = canvas.assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(R.string.sketchpad_canvas_state_pan, 150, brushLabel),
                ),
            )

            // Focus, capture via Enter, pan with arrows, and exit via Escape without drawing any stroke.
            val _ = canvas.performScrollTo().requestFocus()
            composeRule.waitForIdle()
            val _ = canvas.performKeyInput {
                pressKey(Key.Enter)
                pressKey(Key.DirectionRight)
                pressKey(Key.DirectionDown)
                pressKey(Key.DirectionCenter)
            }
            composeRule.waitForIdle()
            val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))
            assertTrue("Panning with D-pad must not commit any strokes", strokeEngine.committedStrokes.isEmpty())
            assertFalse("Panning with D-pad must not leave a stroke in progress", strokeEngine.isStrokeInProgress)

            val _ = canvas.performKeyInput { pressKey(Key.Escape) }
            composeRule.waitForIdle()
            val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
            assertFalse("Exiting D-pad capture with Escape must not dismiss the dialog", dismissed.get())

            // Reset View restores 100% zoom and clears pan offsets; toggling back to Draw restores default stateDescription.
            composeRule.onNodeWithTag("sketchpad_reset_view_btn").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = canvas.assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(R.string.sketchpad_canvas_state_pan, 100, brushLabel),
                ),
            )

            composeRule.onNodeWithTag("sketchpad_pan_mode_toggle").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("sketchpad_pan_mode_toggle").assertIsNotSelected()
            val _ = canvas.assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(R.string.sketchpad_canvas_state, 100, brushLabel),
                ),
            )
        } finally {
            val _ = host.session.localTextures.clear()
        }
    }

    @Test
    fun sketchpadPanModeToggleAndStatusReflowWithoutClippingAtNarrowWidth() {
        RuntimeEnvironment.setQualifiers("w320dp-h800dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()

        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LocalTextureSketchpadDialog(
                            host = host,
                            displayName = "Narrow Pan Toggle Test",
                            onBoundLocalTexture = {},
                            onPromoteToUpload = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onNodeWithTag("sketchpad_dialog_root").getBoundsInRoot()
            val maxRight = rootBounds.right + 1.dp

            for (tag in listOf("sketchpad_pan_mode_toggle", "sketchpad_live_status")) {
                val bounds = composeRule.onNodeWithTag(tag)
                    .performScrollTo()
                    .assertIsDisplayed()
                    .getBoundsInRoot()
                assertTrue(
                    "$tag right (${bounds.right}) must fit within dialog root ($maxRight)",
                    bounds.right <= maxRight,
                )
                assertTrue(
                    "$tag left (${bounds.left}) must stay inside dialog root (${rootBounds.left})",
                    bounds.left >= rootBounds.left - 1.dp,
                )
            }
        } finally {
            val _ = host.session.localTextures.clear()
        }
    }

    private fun collectSystemGestureExclusionRects(root: View): List<android.graphics.Rect> {
        val rects = mutableListOf<android.graphics.Rect>()
        fun visit(view: View) {
            val _ = rects.addAll(view.systemGestureExclusionRects)
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    visit(view.getChildAt(i))
                }
            }
        }
        visit(root)
        return rects
    }
}
