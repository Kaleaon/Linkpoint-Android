package app.linkpoint.viewer.ui

import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.CameraPassthroughLens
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
import org.robolectric.annotation.Config
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/**
 * Behavioral Robolectric Compose and binder lifecycle tests for [CameraPassthroughPreviewLayer]
 * and [defaultPassthroughCameraSessionBinder].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = TestLinkpointApp::class)
class WorldCameraPassthroughComposeRobolectricTest {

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

        val fakeBinder: PassthroughCameraSessionBinder = { previewView, _, _, onError ->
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
        assertEquals(PreviewView.ImplementationMode.COMPATIBLE, pv?.implementationMode)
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
        val disposeCalls = AtomicInteger(0)
        val previewViewUpdates = ArrayList<PreviewView?>()

        val fakeBinder: PassthroughCameraSessionBinder = { _, lens, owner, _ ->
            boundLenses += lens
            boundOwners += owner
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
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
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
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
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
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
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
}
