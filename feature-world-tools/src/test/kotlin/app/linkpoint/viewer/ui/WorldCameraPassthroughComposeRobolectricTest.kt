package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Size
import android.view.SurfaceView
import android.view.TextureView
import android.widget.FrameLayout
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.PixelCopyCapturePolicy
import app.linkpoint.viewer.world.SnapshotCapture
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/**
 * Behavioral Robolectric Compose and binder lifecycle tests for [CameraPassthroughPreviewLayer]
 * and [defaultPassthroughCameraSessionBinder].
 */
@RunWith(RobolectricTestRunner::class)
class WorldCameraPassthroughComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private class FakePassthroughCameraProvider(
        private val availableSelectors: Set<CameraSelector> = setOf(
            CameraSelector.DEFAULT_BACK_CAMERA,
            CameraSelector.DEFAULT_FRONT_CAMERA,
        ),
        private val bindFailure: Throwable? = null,
    ) : PassthroughCameraProvider {
        val boundSelectors = ArrayList<CameraSelector>()
        val boundPreviews = ArrayList<Preview>()
        val unboundPreviews = ArrayList<Preview>()

        override fun hasCamera(cameraSelector: CameraSelector): Boolean = cameraSelector in availableSelectors

        override fun bindToLifecycle(
            lifecycleOwner: LifecycleOwner,
            cameraSelector: CameraSelector,
            preview: Preview,
        ) {
            bindFailure?.let { throw it }
            boundSelectors += cameraSelector
            boundPreviews += preview
        }

        override fun unbind(preview: Preview) {
            unboundPreviews += preview
        }
    }

    @Test
    fun passthroughPreviewLayerDoesNotRebindOnParentRecompositionAndUsesUpdatedCallbacks() {
        val owner = FakeLifecycleOwner().apply {
            registry.currentState = Lifecycle.State.RESUMED
        }
        val bindCalls = AtomicInteger(0)
        val disposeCalls = AtomicInteger(0)
        var capturedPreviewView: PreviewView? = null
        var capturedErrorCallback: ((String?) -> Unit)? = null
        var hudTick by mutableIntStateOf(0)
        val errorsByTick = ArrayList<Pair<Int, String?>>()

        val fakeBinder: PassthroughCameraSessionBinder = { previewView, _, _, _, onError ->
            val _ = bindCalls.incrementAndGet()
            capturedPreviewView = previewView
            capturedErrorCallback = onError
            {
                val _ = disposeCalls.incrementAndGet()
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val tick = hudTick
                Box(modifier = Modifier.size(360.dp, 640.dp)) {
                    CameraPassthroughPreviewLayer(
                        lens = CameraPassthroughLens.REAR,
                        lifecycleOwner = owner,
                        onPreviewViewChanged = { pv -> capturedPreviewView = pv },
                        onCameraError = { err -> errorsByTick += tick to err },
                        modifier = Modifier
                            .size(360.dp, 640.dp)
                            .testTag("world_camera_passthrough_preview"),
                        cameraSessionBinder = fakeBinder,
                    )
                    Text(
                        text = "HUD $tick",
                        modifier = Modifier.testTag("hud_tick"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_camera_passthrough_preview").assertIsDisplayed()
        assertEquals(1, bindCalls.get())
        assertEquals(0, disposeCalls.get())
        val pv = capturedPreviewView
        assertNotNull(pv)
        assertEquals(PreviewView.ImplementationMode.PERFORMANCE, pv?.implementationMode)
        assertEquals(PreviewView.ScaleType.FILL_CENTER, pv?.scaleType)

        // Trigger multiple parent recompositions with fresh inline lambdas.
        composeRule.runOnIdle { hudTick = 1 }
        composeRule.waitForIdle()
        composeRule.runOnIdle { hudTick = 2 }
        composeRule.waitForIdle()
        composeRule.runOnIdle { hudTick = 3 }
        composeRule.waitForIdle()

        assertEquals("Recomposition must not rebind CameraX", 1, bindCalls.get())
        assertEquals("Recomposition must not dispose CameraX", 0, disposeCalls.get())

        // Reporting an error through the original binder callback must hit the latest lambda via rememberUpdatedState.
        capturedErrorCallback?.invoke("Camera busy")
        assertEquals(listOf(3 to "Camera busy"), errorsByTick)
    }

    @Test
    fun passthroughPreviewLayerRebindsOnLensAndLifecycleChangesAndClearsPreviewOnDispose() {
        val ownerA = FakeLifecycleOwner().apply { registry.currentState = Lifecycle.State.RESUMED }
        val ownerB = FakeLifecycleOwner().apply { registry.currentState = Lifecycle.State.RESUMED }
        var activeLens by mutableStateOf(CameraPassthroughLens.REAR)
        var activeOwner by mutableStateOf<LifecycleOwner>(ownerA)
        var visible by mutableStateOf(true)

        val boundLenses = ArrayList<CameraPassthroughLens>()
        val boundOwners = ArrayList<LifecycleOwner>()
        val boundTiers = ArrayList<DeviceTier>()
        val disposeCalls = AtomicInteger(0)
        val previewViewUpdates = ArrayList<PreviewView?>()

        val fakeBinder: PassthroughCameraSessionBinder = { _, lens, owner, tier, _ ->
            boundLenses += lens
            boundOwners += owner
            boundTiers += tier
            {
                val _ = disposeCalls.incrementAndGet()
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(360.dp, 640.dp)) {
                    if (visible) {
                        CameraPassthroughPreviewLayer(
                            lens = activeLens,
                            lifecycleOwner = activeOwner,
                            onPreviewViewChanged = { previewViewUpdates += it },
                            onCameraError = {},
                            modifier = Modifier.size(360.dp, 640.dp),
                            cameraSessionBinder = fakeBinder,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(listOf(CameraPassthroughLens.REAR), boundLenses)
        assertEquals(listOf<LifecycleOwner>(ownerA), boundOwners)
        assertEquals(0, disposeCalls.get())
        val initialPreview = previewViewUpdates.lastOrNull()
        assertNotNull(initialPreview)

        // Switching lens disposes old session and rebinds with FRONT without clearing PreviewView.
        composeRule.runOnIdle { activeLens = CameraPassthroughLens.FRONT }
        composeRule.waitForIdle()
        assertEquals(listOf(CameraPassthroughLens.REAR, CameraPassthroughLens.FRONT), boundLenses)
        assertEquals(1, disposeCalls.get())
        assertSame(initialPreview, previewViewUpdates.lastOrNull())

        // Switching lifecycleOwner disposes old session and rebinds with ownerB.
        composeRule.runOnIdle { activeOwner = ownerB }
        composeRule.waitForIdle()
        assertEquals(listOf<LifecycleOwner>(ownerA, ownerA, ownerB), boundOwners)
        assertEquals(2, disposeCalls.get())

        // Removing the layer disposes the final session and notifies onPreviewViewChanged(null).
        composeRule.runOnIdle { visible = false }
        composeRule.waitForIdle()
        assertEquals(3, disposeCalls.get())
        assertNull(previewViewUpdates.lastOrNull())
    }

    @Test
    fun defaultPassthroughCameraSessionBinderSkipsBindAndSuppressesErrorWhenDisposedBeforeProviderResolves() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val previewView = PreviewView(app)
        val owner = FakeLifecycleOwner().apply { registry.currentState = Lifecycle.State.RESUMED }
        var pendingOnReady: ((() -> PassthroughCameraProvider) -> Unit)? = null
        var getProviderCalls = 0
        val errors = ArrayList<String?>()

        val dispose = defaultPassthroughCameraSessionBinder(
            previewView = previewView,
            lens = CameraPassthroughLens.REAR,
            lifecycleOwner = owner,
            onCameraError = { errors += it },
            providerLoader = PassthroughCameraProviderLoader { _, _, onReady ->
                pendingOnReady = onReady
            },
            mainExecutorProvider = { Executor { it.run() } },
        )

        assertNotNull(pendingOnReady)

        // Dispose BEFORE providerFuture resolves: must not call blocking get() or report errors.
        dispose()

        pendingOnReady?.invoke {
            getProviderCalls++
            throw IllegalStateException("Should not resolve provider after disposal")
        }

        assertEquals(0, getProviderCalls)
        assertTrue("Errors must be suppressed after disposal", errors.isEmpty())
    }

    @Test
    fun defaultPassthroughCameraSessionBinderUsesSelectiveUnbindAndFallbackLens() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val previewView = PreviewView(app)
        val owner = FakeLifecycleOwner().apply { registry.currentState = Lifecycle.State.RESUMED }
        val fakeProvider = FakePassthroughCameraProvider(
            availableSelectors = setOf(CameraSelector.DEFAULT_BACK_CAMERA),
        )
        var pendingOnReady: ((() -> PassthroughCameraProvider) -> Unit)? = null
        val errors = ArrayList<String?>()

        val dispose = defaultPassthroughCameraSessionBinder(
            previewView = previewView,
            lens = CameraPassthroughLens.FRONT,
            lifecycleOwner = owner,
            onCameraError = { errors += it },
            providerLoader = PassthroughCameraProviderLoader { _, _, onReady ->
                pendingOnReady = onReady
            },
            mainExecutorProvider = { Executor { it.run() } },
        )

        pendingOnReady?.invoke { fakeProvider }

        assertEquals(listOf(CameraSelector.DEFAULT_BACK_CAMERA), fakeProvider.boundSelectors)
        assertEquals(1, fakeProvider.boundPreviews.size)
        assertEquals(listOf<String?>(null), errors)
        assertTrue(fakeProvider.unboundPreviews.isEmpty())

        // Dispose selectively unbinds only the bound Preview (and is idempotent).
        dispose()
        dispose()
        assertEquals(fakeProvider.boundPreviews, fakeProvider.unboundPreviews)
    }

    @Test
    fun defaultPassthroughCameraSessionBinderRoutesBindFailureToOnCameraError() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val previewView = PreviewView(app)
        val owner = FakeLifecycleOwner().apply { registry.currentState = Lifecycle.State.RESUMED }
        val fakeProvider = FakePassthroughCameraProvider(
            bindFailure = IllegalArgumentException("Concurrent camera limit exceeded"),
        )
        val errors = ArrayList<String?>()

        val dispose = defaultPassthroughCameraSessionBinder(
            previewView = previewView,
            lens = CameraPassthroughLens.REAR,
            lifecycleOwner = owner,
            onCameraError = { errors += it },
            providerLoader = PassthroughCameraProviderLoader { _, _, onReady ->
                onReady { fakeProvider }
            },
            mainExecutorProvider = { Executor { it.run() } },
        )

        assertEquals(listOf<String?>("Concurrent camera limit exceeded"), errors)
        dispose()
        assertFalse(fakeProvider.unboundPreviews.isNotEmpty())
    }

    @Test
    fun capturePassthroughPreviewBitmapUsesSuspendingSurfaceCopyWhenSurfaceViewChildPresent() = runTest {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val previewView = PreviewView(app)
        val childSurfaceView = SurfaceView(app)
        previewView.addView(childSurfaceView)
        val expectedBitmap = createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(10, 90, 180))
        }
        var copiedSurfaceView: SurfaceView? = null
        var copiedMaxLongEdge = -1
        var fallbackCalls = 0

        val captured = capturePassthroughPreviewBitmap(
            previewView = previewView,
            maxLongEdgePx = 1280,
            captureSurface = { sv, maxEdge ->
                yield()
                copiedSurfaceView = sv
                copiedMaxLongEdge = maxEdge
                expectedBitmap
            },
            fallbackTextureBitmap = {
                fallbackCalls++
                null
            },
        )
        try {
            assertSame(childSurfaceView, copiedSurfaceView)
            assertEquals(1280, copiedMaxLongEdge)
            assertSame(expectedBitmap, captured)
            assertEquals("TextureView fallback must not be called when SurfaceView child exists", 0, fallbackCalls)
        } finally {
            if (!expectedBitmap.isRecycled) expectedBitmap.recycle()
        }
    }

    @Test
    fun capturePassthroughPreviewBitmapReturnsNullWithoutTextureFallbackWhenSurfaceCopyFails() = runTest {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val previewView = PreviewView(app)
        previewView.addView(SurfaceView(app))
        var captureSurfaceCalls = 0
        var fallbackCalls = 0

        val captured = capturePassthroughPreviewBitmap(
            previewView = previewView,
            captureSurface = { _, _ ->
                yield()
                captureSurfaceCalls++
                null
            },
            fallbackTextureBitmap = {
                fallbackCalls++
                createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            },
        )

        assertNull(captured)
        assertEquals(1, captureSurfaceCalls)
        assertEquals("Failed SurfaceView PixelCopy must not fall back to PreviewView.bitmap", 0, fallbackCalls)
    }

    @Test
    fun capturePassthroughPreviewBitmapFallsBackToTextureViewBitmapWhenNoSurfaceViewChildPresent() = runTest {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val previewView = PreviewView(app)
        previewView.addView(TextureView(app))
        val fallbackBitmap = createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(40, 160, 80))
        }
        var captureSurfaceCalls = 0
        var fallbackPreviewArg: PreviewView? = null

        val captured = capturePassthroughPreviewBitmap(
            previewView = previewView,
            captureSurface = { _, _ ->
                captureSurfaceCalls++
                null
            },
            fallbackTextureBitmap = { pv ->
                fallbackPreviewArg = pv
                fallbackBitmap
            },
        )
        try {
            assertEquals(0, captureSurfaceCalls)
            assertSame(previewView, fallbackPreviewArg)
            assertSame(fallbackBitmap, captured)
        } finally {
            if (!fallbackBitmap.isRecycled) fallbackBitmap.recycle()
        }
    }

    @Test
    fun capturePassthroughPreviewBitmapScalesOversizedTextureViewFallbackToMaxLongEdge() = runTest {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val previewView = PreviewView(app)
        previewView.addView(TextureView(app))
        val oversizedFallback = createBitmap(2560, 1440, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(40, 160, 80))
        }

        val captured = capturePassthroughPreviewBitmap(
            previewView = previewView,
            maxLongEdgePx = 1280,
            captureSurface = { _, _ -> null },
            fallbackTextureBitmap = { oversizedFallback },
        )
        assertNotNull(captured)
        val bmp = captured!!
        try {
            assertEquals(1280, bmp.width)
            assertEquals(720, bmp.height)
            assertTrue("Original oversized TextureView bitmap must be recycled after scaling", oversizedFallback.isRecycled)
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    @Test
    fun capturePassthroughPreviewBitmapFindsNestedSurfaceViewChild() = runTest {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val previewView = PreviewView(app)
        val container = FrameLayout(app)
        val nestedSurfaceView = SurfaceView(app)
        container.addView(nestedSurfaceView)
        previewView.addView(container)
        var copiedSurfaceView: SurfaceView? = null

        val captured = capturePassthroughPreviewBitmap(
            previewView = previewView,
            captureSurface = { sv, _ ->
                copiedSurfaceView = sv
                null
            },
            fallbackTextureBitmap = { null },
        )

        assertNull(captured)
        assertSame(nestedSurfaceView, copiedSurfaceView)
    }

    @Test
    fun defaultPassthroughCameraSessionBinderAppliesTierBasedResolutionSelector() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val previewView = PreviewView(app)
        val owner = FakeLifecycleOwner().apply { registry.currentState = Lifecycle.State.RESUMED }

        val constrainedProvider = FakePassthroughCameraProvider()
        val disposeConstrained = defaultPassthroughCameraSessionBinder(
            previewView = previewView,
            lens = CameraPassthroughLens.REAR,
            lifecycleOwner = owner,
            onCameraError = {},
            deviceTier = DeviceTier.CONSTRAINED,
            providerLoader = PassthroughCameraProviderLoader { _, _, onReady ->
                onReady { constrainedProvider }
            },
            mainExecutorProvider = { Executor { it.run() } },
        )
        try {
            val preview = constrainedProvider.boundPreviews.single()
            val strategy = preview.resolutionSelector?.resolutionStrategy
            assertNotNull("Expected ResolutionStrategy on constrained Preview", strategy)
            assertEquals(Size(1280, 720), strategy?.boundSize)
            assertEquals(ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER, strategy?.fallbackRule)
        } finally {
            disposeConstrained()
        }

        val standardProvider = FakePassthroughCameraProvider()
        val disposeStandard = defaultPassthroughCameraSessionBinder(
            previewView = previewView,
            lens = CameraPassthroughLens.REAR,
            lifecycleOwner = owner,
            onCameraError = {},
            deviceTier = DeviceTier.STANDARD,
            providerLoader = PassthroughCameraProviderLoader { _, _, onReady ->
                onReady { standardProvider }
            },
            mainExecutorProvider = { Executor { it.run() } },
        )
        try {
            val preview = standardProvider.boundPreviews.single()
            val strategy = preview.resolutionSelector?.resolutionStrategy
            assertNotNull("Expected ResolutionStrategy on standard Preview", strategy)
            assertEquals(Size(1920, 1080), strategy?.boundSize)
            assertEquals(ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER, strategy?.fallbackRule)
        } finally {
            disposeStandard()
        }
    }

    @Test
    fun capturePassthroughCompositeBitmapRecyclesSuspendingCameraFrameWhenOverlaySurfaceUnavailable() = runTest {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val overlaySurfaceView = SurfaceView(app)
        val cameraFrame = createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(25, 75, 125))
        }

        val result = SnapshotCapture.capturePassthroughCompositeBitmap(
            surfaceView = overlaySurfaceView,
            cameraBackgroundProvider = {
                yield()
                cameraFrame
            },
            capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
        )

        assertNull(result)
        assertTrue("Camera background bitmap must be recycled when 3D overlay capture returns null", cameraFrame.isRecycled)
    }
}
