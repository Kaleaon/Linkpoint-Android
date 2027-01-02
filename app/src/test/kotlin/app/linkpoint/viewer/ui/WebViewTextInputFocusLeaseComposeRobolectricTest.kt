package app.linkpoint.viewer.ui

import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.FakeWebViewProfileBackend
import app.linkpoint.viewer.data.GridWebViewStorageManager
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.attachWorldTextInputFocusLease
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
class WebViewTextInputFocusLeaseComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun attachWorldTextInputFocusLeaseChainsExistingListenerClearsHeldKeysAndReleasesIdempotently() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val worldInput = WorldInputController().apply {
            worldActive = true
            viewportFocused = true
            overlayOpen = false
        }
        assertTrue(worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue("Expected forward axis active before focus", worldInput.axes.value.moveForward > 0.5f)

        val view = View(app)
        val priorEvents = mutableListOf<Boolean>()
        val priorListener = View.OnFocusChangeListener { _, hasFocus -> priorEvents += hasFocus }
        view.onFocusChangeListener = priorListener

        val binding = view.attachWorldTextInputFocusLease(worldInput)
        assertFalse(worldInput.textInputFocused)
        assertEquals(0, worldInput.activeTextInputFocusCount)

        // Focus gain acquires lease, clears held movement, and invokes prior listener.
        view.onFocusChangeListener.onFocusChange(view, true)
        assertTrue(worldInput.textInputFocused)
        assertEquals(1, worldInput.activeTextInputFocusCount)
        assertEquals(0f, worldInput.axes.value.moveForward, 0.001f)
        assertEquals(listOf(true), priorEvents)

        // Duplicate focus gain does not leak a second lease.
        view.onFocusChangeListener.onFocusChange(view, true)
        assertEquals(1, worldInput.activeTextInputFocusCount)

        // Focus loss releases lease and invokes prior listener.
        view.onFocusChangeListener.onFocusChange(view, false)
        assertFalse(worldInput.textInputFocused)
        assertEquals(0, worldInput.activeTextInputFocusCount)
        assertEquals(listOf(true, true, false), priorEvents)

        // Re-focus then release() restores prior listener and is idempotent.
        view.onFocusChangeListener.onFocusChange(view, true)
        assertEquals(1, worldInput.activeTextInputFocusCount)
        binding.release()
        binding.release()
        assertFalse(worldInput.textInputFocused)
        assertEquals(0, worldInput.activeTextInputFocusCount)
        assertSame(priorListener, view.onFocusChangeListener)
    }

    @Test
    fun sharedMediaWebViewCanvasAcquiresAndReleasesLeaseAcrossFocusLossDetachRecompositionCrashAndDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.worldInput.worldActive = true
        host.worldInput.viewportFocused = true
        host.worldInput.overlayOpen = false

        val backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        val storage = GridWebViewStorageManager(
            initialGridKey = Grid.AGNI.key,
            backend = backend,
            mainThreadExecutor = { it.run() },
        )

        var activeGridCacheKey by mutableStateOf(GridCacheKey.fromGrid(Grid.AGNI))
        var generation by mutableIntStateOf(0)
        var showCanvas by mutableStateOf(true)
        var latestWebView: WebView? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides host.worldInput) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showCanvas) {
                        SharedMediaWebViewCanvas(
                            url = "https://secondlife.com/destinations",
                            isMuted = false,
                            gridCacheKey = activeGridCacheKey,
                            generation = generation,
                            webViewStorage = storage,
                            onWebViewReady = { latestWebView = it },
                            onPageTitleChanged = {},
                            onNavStateChanged = { _, _, _ -> },
                            onInterceptNavigation = { false },
                            onError = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val firstWebView = requireNotNull(latestWebView)
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)

        // Hold movement key, then focus WebView -> lease acquired and held keys cleared.
        assertTrue(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(host.worldInput.axes.value.moveForward > 0.5f)
        composeRule.runOnUiThread {
            firstWebView.onFocusChangeListener.onFocusChange(firstWebView, true)
        }
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(1, host.worldInput.activeTextInputFocusCount)
        assertEquals(0f, host.worldInput.axes.value.moveForward, 0.001f)
        assertFalse(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))

        // Focus loss releases lease back to zero.
        composeRule.runOnUiThread {
            firstWebView.onFocusChangeListener.onFocusChange(firstWebView, false)
        }
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)

        // Focus again, then trigger onRenderProcessGone -> lease released immediately.
        composeRule.runOnUiThread {
            firstWebView.onFocusChangeListener.onFocusChange(firstWebView, true)
        }
        assertEquals(1, host.worldInput.activeTextInputFocusCount)
        composeRule.runOnUiThread {
            val client = shadowOf(firstWebView).webViewClient
            assertNotNull(client)
            val _ = client.onRenderProcessGone(firstWebView, null)
        }
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)

        // Recompose with new generation -> fresh WebView acquires lease; gridCacheKey change releases without leak.
        composeRule.runOnUiThread { generation = 1 }
        composeRule.waitForIdle()
        val secondWebView = requireNotNull(latestWebView)
        composeRule.runOnUiThread {
            secondWebView.onFocusChangeListener.onFocusChange(secondWebView, true)
        }
        assertEquals(1, host.worldInput.activeTextInputFocusCount)

        composeRule.runOnUiThread {
            activeGridCacheKey = GridCacheKey.fromGrid(Grid.OSGRID)
        }
        composeRule.waitForIdle()
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)

        // Focus third WebView, then unmount composable -> lease released on DisposableEffect.onDispose.
        val thirdWebView = requireNotNull(latestWebView)
        composeRule.runOnUiThread {
            thirdWebView.onFocusChangeListener.onFocusChange(thirdWebView, true)
        }
        assertEquals(1, host.worldInput.activeTextInputFocusCount)

        composeRule.runOnUiThread { showCanvas = false }
        composeRule.waitForIdle()
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)
    }

    @Test
    fun slurlWebViewAcquiresAndReleasesLeaseAcrossFocusLossRecompositionCrashAndDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.worldInput.worldActive = true
        host.worldInput.viewportFocused = true
        host.worldInput.overlayOpen = false

        val backend = FakeWebViewProfileBackend(multiProfileSupported = true)
        val storage = GridWebViewStorageManager(
            initialGridKey = Grid.AGNI.key,
            backend = backend,
            mainThreadExecutor = { it.run() },
        )

        var reloadKey by mutableStateOf("reload-1")
        var showSlurlWebView by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides host.worldInput) {
                MaterialTheme {
                    if (showSlurlWebView) {
                        SlurlWebView(
                            url = "https://secondlife.com/destinations",
                            reloadKey = reloadKey,
                            gridCacheKey = GridCacheKey.fromGrid(Grid.AGNI),
                            webViewStorage = storage,
                            onSlurlSelected = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(1, backend.boundProfiles.size)
        val firstWebView = backend.boundProfiles[0].first
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)

        // Focus WebView -> lease acquired and held movement cleared.
        assertTrue(host.worldInput.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        composeRule.runOnUiThread {
            firstWebView.onFocusChangeListener.onFocusChange(firstWebView, true)
        }
        assertTrue(host.worldInput.textInputFocused)
        assertEquals(1, host.worldInput.activeTextInputFocusCount)
        assertEquals(0f, host.worldInput.axes.value.moveForward, 0.001f)

        // Changing reloadKey while focused disposes the old WebView and releases its lease.
        composeRule.runOnUiThread { reloadKey = "reload-2" }
        composeRule.waitForIdle()
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)

        assertEquals(2, backend.boundProfiles.size)
        val secondWebView = backend.boundProfiles[1].first
        composeRule.runOnUiThread {
            secondWebView.onFocusChangeListener.onFocusChange(secondWebView, true)
        }
        assertEquals(1, host.worldInput.activeTextInputFocusCount)

        // onRenderProcessGone releases lease immediately.
        composeRule.runOnUiThread {
            val client = shadowOf(secondWebView).webViewClient
            assertNotNull(client)
            val _ = client.onRenderProcessGone(secondWebView, null)
        }
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)

        // Re-create via reloadKey, focus, then dispose composable -> lease released cleanly.
        composeRule.runOnUiThread { reloadKey = "reload-3" }
        composeRule.waitForIdle()
        assertEquals(3, backend.boundProfiles.size)
        val thirdWebView = backend.boundProfiles[2].first
        composeRule.runOnUiThread {
            thirdWebView.onFocusChangeListener.onFocusChange(thirdWebView, true)
        }
        assertEquals(1, host.worldInput.activeTextInputFocusCount)

        composeRule.runOnUiThread { showSlurlWebView = false }
        composeRule.waitForIdle()
        assertFalse(host.worldInput.textInputFocused)
        assertEquals(0, host.worldInput.activeTextInputFocusCount)
    }

    @Test
    fun joinAccountSheetRebindsFocusLeaseWhenControllerChangesAndReleasesOnCrashAndDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val firstController = WorldInputController().apply {
            worldActive = true
            viewportFocused = true
            overlayOpen = false
        }
        val secondController = WorldInputController().apply {
            worldActive = true
            viewportFocused = true
            overlayOpen = false
        }

        var activeController by mutableStateOf<WorldInputController?>(firstController)
        var registerUrl by mutableStateOf(Grid.AGNI.registerUrl)
        var showSheet by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides activeController) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showSheet) {
                        JoinAccountSheet(
                            host = host,
                            grid = Grid.AGNI,
                            registerUrl = registerUrl,
                            onDismiss = { showSheet = false },
                            onJoinComplete = { _, _ -> },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val firstWebView = requireNotNull(findWebViewInShownDialogs())
        assertFalse(firstController.textInputFocused)
        assertEquals(0, firstController.activeTextInputFocusCount)
        assertEquals(0, secondController.activeTextInputFocusCount)

        // Focus WebView -> acquires lease on firstController.
        composeRule.runOnUiThread {
            firstWebView.isFocusable = true
            firstWebView.isFocusableInTouchMode = true
            val _ = firstWebView.requestFocus()
            if (!firstWebView.hasFocus()) {
                firstWebView.onFocusChangeListener?.onFocusChange(firstWebView, true)
            }
        }
        assertTrue(firstController.textInputFocused)
        assertEquals(1, firstController.activeTextInputFocusCount)
        assertEquals(0, secondController.activeTextInputFocusCount)

        // Swap LocalWorldInputController -> releases lease on firstController and binds secondController.
        composeRule.runOnUiThread { activeController = secondController }
        composeRule.waitForIdle()
        assertFalse(firstController.textInputFocused)
        assertEquals(0, firstController.activeTextInputFocusCount)
        if (!firstWebView.hasFocus()) {
            composeRule.runOnUiThread {
                firstWebView.onFocusChangeListener?.onFocusChange(firstWebView, true)
            }
        }
        assertTrue(secondController.textInputFocused)
        assertEquals(1, secondController.activeTextInputFocusCount)

        // Swapping LocalWorldInputController to null releases the active lease without crashing.
        composeRule.runOnUiThread { activeController = null }
        composeRule.waitForIdle()
        assertFalse(secondController.textInputFocused)
        assertEquals(0, secondController.activeTextInputFocusCount)

        // Swapping back to firstController rebinds cleanly, and renderer crash releases the lease.
        composeRule.runOnUiThread { activeController = firstController }
        composeRule.waitForIdle()
        if (!firstController.textInputFocused) {
            composeRule.runOnUiThread {
                firstWebView.onFocusChangeListener?.onFocusChange(firstWebView, true)
            }
        }
        assertEquals(1, firstController.activeTextInputFocusCount)
        composeRule.runOnUiThread {
            val client = shadowOf(firstWebView).webViewClient
            assertNotNull(client)
            val _ = client.onRenderProcessGone(firstWebView, null)
        }
        composeRule.waitForIdle()
        assertFalse(firstController.textInputFocused)
        assertEquals(0, firstController.activeTextInputFocusCount)

        // Recovering with a new URL creates a fresh WebView whose lease releases cleanly on disposal.
        composeRule.runOnUiThread { registerUrl = "${Grid.AGNI.registerUrl}?retry=1" }
        composeRule.waitForIdle()
        val recoveredWebView = requireNotNull(findWebViewInShownDialogs())
        composeRule.runOnUiThread {
            recoveredWebView.onFocusChangeListener?.onFocusChange(recoveredWebView, true)
        }
        assertEquals(1, firstController.activeTextInputFocusCount)

        composeRule.runOnUiThread { showSheet = false }
        composeRule.waitForIdle()
        assertFalse(firstController.textInputFocused)
        assertEquals(0, firstController.activeTextInputFocusCount)
    }

    private fun findWebViewInShownDialogs(): WebView? {
        for (dialog in ShadowDialog.getShownDialogs().asReversed()) {
            val found = findFirstWebView(dialog.window?.decorView)
            if (found != null) return found
        }
        return null
    }

    private fun findFirstWebView(view: View?): WebView? {
        if (view == null) return null
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                val found = findFirstWebView(view.getChildAt(index))
                if (found != null) return found
            }
        }
        return null
    }
}
