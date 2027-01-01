package app.linkpoint.viewer.ui

import android.net.Uri
import android.view.KeyEvent
import android.view.MotionEvent
import android.webkit.WebBackForwardList
import android.webkit.WebHistoryItem
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.MediaNavigateResult
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.net.ParcelMediaHttpGuard
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Behavioral Robolectric security tests for Shared Media WebView hardening:
 * strict TLS (`MIXED_CONTENT_NEVER_ALLOW`), geolocation/file/content access disabled,
 * navigation scheme/IP blocking, and `shouldInterceptRequest` public-only DNS enforcement.
 */
@RunWith(RobolectricTestRunner::class)
class SharedMediaWebViewSecurityRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun fakeRequest(url: String, isMainFrame: Boolean): WebResourceRequest = object : WebResourceRequest {
        override fun getUrl(): Uri = url.toUri()
        override fun isForMainFrame(): Boolean = isMainFrame
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = true
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    private fun buildTestPublicOnlyDns(): Dns {
        val fakeRecords = mapOf(
            "loopback4.example" to listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))),
            "loopback6.example" to listOf(InetAddress.getByAddress(ByteArray(16).apply { this[15] = 1 })),
            "rfc1918-10.example" to listOf(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1))),
            "rfc1918-172.example" to listOf(InetAddress.getByAddress(byteArrayOf(172.toByte(), 16, 0, 1))),
            "rfc1918-192.example" to listOf(InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 1))),
            "linklocal4.example" to listOf(InetAddress.getByAddress(byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()))),
            "cgnat.example" to listOf(InetAddress.getByAddress(byteArrayOf(100, 64, 0, 1))),
            "ula6.example" to listOf(InetAddress.getByAddress(byteArrayOf(0xFD.toByte(), 0x12, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1))),
            "multicast4.example" to listOf(InetAddress.getByAddress(byteArrayOf(224.toByte(), 0, 0, 1))),
            "mixed.example" to listOf(
                InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)),
                InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 0, 5)),
            ),
            "public4.example" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
            "public6.example" to listOf(
                InetAddress.getByAddress(
                    byteArrayOf(0x26, 0x06, 0x47, 0x00, 0x47, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0x11, 0x11),
                ),
            ),
            "secondlife.com" to listOf(InetAddress.getByAddress(byteArrayOf(216.toByte(), 82, 2, 10))),
            "login.agni.lindenlab.com" to listOf(InetAddress.getByAddress(byteArrayOf(216.toByte(), 82, 2, 20))),
            "osgrid.org" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
            "login.osgrid.org" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
            "kitely.com" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
            "grid.kitely.com" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
            "github.com" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
            "gist.github.com" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
            "api.github.com" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
            "githubusercontent.com" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
            "raw.githubusercontent.com" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
            "evilgithub.com" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
            "notosgrid.org" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
        )
        return ParcelMediaHttpGuard.PublicOnlyDns(
            delegate = Dns { host -> fakeRecords[host] ?: throw UnknownHostException(host) },
        )
    }

    @Test
    fun configureSharedMediaWebViewEnforcesNeverAllowMixedContentAndDisablesFileAccess() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val webView = WebView(app)
        configureSharedMediaWebView(webView)

        assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, webView.settings.mixedContentMode)
        assertFalse(webView.settings.allowFileAccess)
        assertFalse(webView.settings.allowContentAccess)
    }

    @Test
    fun configureSharedMediaWebViewSetsBoundRendererPriorityWaivedWhenNotVisible() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var recordedPriority: Int? = null
        var recordedWaived: Boolean? = null
        val webView = object : WebView(app) {
            override fun setRendererPriorityPolicy(
                rendererRequestedPriority: Int,
                waivedWhenNotVisible: Boolean,
            ) {
                recordedPriority = rendererRequestedPriority
                recordedWaived = waivedWhenNotVisible
                super.setRendererPriorityPolicy(rendererRequestedPriority, waivedWhenNotVisible)
            }
        }
        configureSharedMediaWebView(webView)

        assertEquals(WebView.RENDERER_PRIORITY_BOUND, recordedPriority)
        assertEquals(true, recordedWaived)
    }

    @Test
    fun shouldOverrideUrlLoadingBlocksDataFileAndNonPublicNavigations() {
        val errors = mutableListOf<SharedMediaStatus>()
        val forwarded = mutableListOf<String>()
        val client = SharedMediaWebViewClient(
            dns = buildTestPublicOnlyDns(),
            onInterceptNavigation = { url ->
                forwarded += url
                false
            },
            onError = { status -> errors += status },
        )

        val blockedNavigations = listOf(
            "data:text/html,<script>fetch('http://127.0.0.1')</script>",
            "file:///etc/passwd",
            "about:srcdoc",
            "javascript:alert(1)",
            "http://127.0.0.1/secret",
            "http://localhost/admin",
            "http://192.168.1.1/router",
            "http://10.0.0.1/internal",
            "http://169.254.169.254/latest/meta-data/",
            "http://[::1]/",
        )
        for (url in blockedNavigations) {
            assertTrue(
                "Expected shouldOverrideUrlLoading to block $url",
                client.shouldOverrideUrlLoading(null, fakeRequest(url, isMainFrame = true)),
            )
        }
        assertTrue("Blocked navigations must not forward to session", forwarded.isEmpty())
        assertEquals(blockedNavigations.size, errors.size)
        for (status in errors) {
            assertEquals(SharedMediaStatusKind.POLICY_NOTICE, status.kind)
            assertFalse("Policy blocks must not be retryable", status.isRetryable)
            assertTrue(
                "Expected localized scheme or non-public address error resource",
                status.message.resId == R.string.world_shared_media_error_unsupported_scheme ||
                    status.message.resId == R.string.world_shared_media_error_non_public_address,
            )
        }

        assertFalse(client.shouldOverrideUrlLoading(null, fakeRequest("https://public4.example/kiosk", isMainFrame = true)))
        assertFalse(client.shouldOverrideUrlLoading(null, fakeRequest("about:blank", isMainFrame = true)))
        assertEquals(listOf("https://public4.example/kiosk", "about:blank"), forwarded)
    }

    @Test
    fun onRenderProcessGoneInvokesCallbackAndEmitsFatalRecoveryStatus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val webView = WebView(app)
        var crashedView: WebView? = null
        val statuses = mutableListOf<SharedMediaStatus>()
        val client = SharedMediaWebViewClient(
            dns = buildTestPublicOnlyDns(),
            onError = { statuses += it },
            onRenderProcessGoneCallback = { crashedView = it },
        )

        assertTrue(client.onRenderProcessGone(webView, null))
        assertTrue("Expected onRenderProcessGoneCallback to receive crashed WebView", crashedView === webView)
        assertEquals(1, statuses.size)
        val status = statuses.single()
        assertEquals(SharedMediaStatusKind.FATAL_CANVAS_RECOVERY, status.kind)
        assertEquals(SharedMediaRecoveryTarget.WEBVIEW_REMOUNT, status.recoveryTarget)
        assertTrue(status.isFatalCanvas)
        assertTrue(status.isRetryable)
        assertEquals(R.string.world_shared_media_recovery_webview_title, status.title?.resId)
        assertEquals(R.string.world_shared_media_recovery_webview_body, status.message.resId)
    }

    @Test
    fun onReceivedErrorEmitsRetryableBannerErrorOnlyForMainFrame() {
        val statuses = mutableListOf<SharedMediaStatus>()
        val client = SharedMediaWebViewClient(
            dns = buildTestPublicOnlyDns(),
            onError = { statuses += it },
        )

        client.onReceivedError(null, fakeRequest("https://public4.example/sub.js", isMainFrame = false), null)
        assertTrue("Subresource errors should not trigger main-frame banner", statuses.isEmpty())

        client.onReceivedError(null, fakeRequest("https://public4.example/page", isMainFrame = true), null)
        assertEquals(1, statuses.size)
        val status = statuses.single()
        assertEquals(SharedMediaStatusKind.RETRYABLE_BANNER_ERROR, status.kind)
        assertEquals(SharedMediaRecoveryTarget.RELOAD_CURRENT, status.recoveryTarget)
        assertTrue(status.isRetryable)
        assertFalse(status.isFatalCanvas)
        assertEquals(R.string.world_shared_media_error_page_load_failed, status.message.resId)
    }

    @Test
    fun shouldInterceptRequestReturns403ForNonHttpSchemesAndNonPublicDnsMainAndSubresources() {
        val client = SharedMediaWebViewClient(dns = buildTestPublicOnlyDns())

        val blockedTargets = listOf(
            "data:text/html,<h1>untrusted</h1>",
            "file:///etc/passwd",
            "content://com.android.contacts/data",
            "blob:https://public4.example/1234",
            "http://127.0.0.1/internal",
            "http://localhost/admin",
            "https://loopback4.example/api",
            "https://loopback6.example/api",
            "https://rfc1918-10.example/api",
            "https://rfc1918-172.example/api",
            "https://rfc1918-192.example/api",
            "http://linklocal4.example/latest/meta-data/",
            "https://cgnat.example/internal",
            "https://ula6.example/internal",
            "http://multicast4.example/stream",
            "https://mixed.example/rebind",
            "https://unresolvable.invalid/resource",
        )

        for (url in blockedTargets) {
            for (isMainFrame in listOf(true, false)) {
                val resp = client.shouldInterceptRequest(null, fakeRequest(url, isMainFrame = isMainFrame))
                assertNotNull("Expected 403 WebResourceResponse for $url (mainFrame=$isMainFrame)", resp)
                assertEquals("Expected HTTP 403 for $url", 403, resp!!.statusCode)
                assertEquals("Expected empty body for blocked $url", 0, resp.data.readBytes().size)
            }
        }

        val allowedTargets = listOf(
            "https://public4.example/index.html",
            "http://public4.example/app.js",
            "https://public6.example/style.css",
            "https://secondlife.com/index.html",
        )
        for (url in allowedTargets) {
            for (isMainFrame in listOf(true, false)) {
                val resp = client.shouldInterceptRequest(null, fakeRequest(url, isMainFrame = isMainFrame))
                assertNull("Expected null (allow) for public URL $url (mainFrame=$isMainFrame)", resp)
            }
        }
    }

    @Test
    fun shouldOverrideUrlLoadingAndInterceptRequestBlockCredentialsAndCleartextTrustedGridHosts() {
        val errors = mutableListOf<SharedMediaStatus>()
        val forwarded = mutableListOf<String>()
        val client = SharedMediaWebViewClient(
            dns = buildTestPublicOnlyDns(),
            onInterceptNavigation = { url ->
                forwarded += url
                false
            },
            onError = { status -> errors += status },
        )

        val blockedUrls = listOf(
            "https://user:pass@public4.example/kiosk",
            "http://user@public4.example/kiosk",
            "http://secondlife.com/media",
            "http://login.agni.lindenlab.com/page",
            "http://github.com/org/repo",
            "http://gist.github.com/a",
            "http://api.github.com/repos",
            "http://API.GITHUB.COM./repos",
            "http://githubusercontent.com/a",
            "http://raw.githubusercontent.com/org/repo/main/a",
            "http://RAW.GITHUBUSERCONTENT.COM./a",
        )

        for (url in blockedUrls) {
            assertTrue(
                "Expected shouldOverrideUrlLoading to block $url",
                client.shouldOverrideUrlLoading(null, fakeRequest(url, isMainFrame = true)),
            )
            for (isMainFrame in listOf(true, false)) {
                val resp = client.shouldInterceptRequest(null, fakeRequest(url, isMainFrame = isMainFrame))
                assertNotNull("Expected 403 WebResourceResponse for $url (mainFrame=$isMainFrame)", resp)
                assertEquals("Expected HTTP 403 for $url", 403, resp!!.statusCode)
            }
        }
        assertTrue("Blocked URLs must not forward to navigation callback", forwarded.isEmpty())
        assertEquals(blockedUrls.size, errors.size)
        for (status in errors) {
            assertEquals(SharedMediaStatusKind.POLICY_NOTICE, status.kind)
            assertFalse(status.isRetryable)
            assertEquals(R.string.world_shared_media_error_non_public_address, status.message.resId)
        }

        // HTTPS on HTTPS-only domains and HTTP on suffix-spoofed third-party hosts remain allowed.
        val allowedUrls = listOf(
            "https://secondlife.com/media",
            "https://osgrid.org/media",
            "https://login.osgrid.org/page",
            "https://kitely.com/media",
            "https://grid.kitely.com/page",
            "http://osgrid.org/media",
            "http://login.osgrid.org/page",
            "http://kitely.com/media",
            "http://grid.kitely.com/page",
            "https://github.com/org/repo",
            "https://gist.github.com/a",
            "https://api.github.com/repos",
            "https://githubusercontent.com/a",
            "https://raw.githubusercontent.com/org/repo/main/a",
            "http://evilgithub.com/stream",
            "http://notosgrid.org/stream",
        )
        for (url in allowedUrls) {
            assertFalse(
                "Expected shouldOverrideUrlLoading to allow $url",
                client.shouldOverrideUrlLoading(null, fakeRequest(url, isMainFrame = true)),
            )
            for (isMainFrame in listOf(true, false)) {
                val resp = client.shouldInterceptRequest(null, fakeRequest(url, isMainFrame = isMainFrame))
                assertNull("Expected null (allow) for $url (mainFrame=$isMainFrame)", resp)
            }
        }
        assertEquals(allowedUrls, forwarded)
    }

    @Test
    fun shouldOverrideUrlLoadingBlocksTopLevelHttpsToHttpDowngradesWhileAllowingUpgradesAndSameScheme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val webView = WebView(app)
        var currentPageUrl: String? = "https://public4.example/start"
        val errors = mutableListOf<SharedMediaStatus>()
        val forwarded = mutableListOf<String>()
        val client = SharedMediaWebViewClient(
            dns = buildTestPublicOnlyDns(),
            currentUrlProvider = { currentPageUrl },
            onInterceptNavigation = { url ->
                forwarded += url
                false
            },
            onError = { status -> errors += status },
        )

        // Top-level HTTPS -> HTTP downgrade must be blocked with a non-retryable POLICY_NOTICE.
        assertTrue(
            client.shouldOverrideUrlLoading(webView, fakeRequest("http://public4.example/insecure", isMainFrame = true)),
        )
        assertTrue(forwarded.isEmpty())
        assertEquals(1, errors.size)
        val downgradeStatus = errors.single()
        assertEquals(SharedMediaStatusKind.POLICY_NOTICE, downgradeStatus.kind)
        assertFalse(downgradeStatus.isRetryable)
        assertEquals(R.string.world_shared_media_error_https_downgrade, downgradeStatus.message.resId)

        // HTTPS -> HTTPS and HTTPS -> about:blank remain allowed.
        assertFalse(client.shouldOverrideUrlLoading(webView, fakeRequest("https://public4.example/next", isMainFrame = true)))
        assertFalse(client.shouldOverrideUrlLoading(webView, fakeRequest("about:blank", isMainFrame = true)))

        // HTTP -> HTTPS upgrade and HTTP -> HTTP third-party navigation remain allowed.
        currentPageUrl = "http://public4.example/stream"
        assertFalse(client.shouldOverrideUrlLoading(webView, fakeRequest("https://public4.example/upgrade", isMainFrame = true)))
        assertFalse(client.shouldOverrideUrlLoading(webView, fakeRequest("http://public4.example/other", isMainFrame = true)))

        assertEquals(
            listOf(
                "https://public4.example/next",
                "about:blank",
                "https://public4.example/upgrade",
                "http://public4.example/other",
            ),
            forwarded,
        )
    }

    @Test
    fun applySharedMediaWebViewInteractivityBlocksInputWhenReadOnlyAndRestoresWhenInteractive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val webView = WebView(app)

        applySharedMediaWebViewInteractivity(webView, canInteract = false)
        assertFalse(webView.isClickable)
        assertFalse(webView.isLongClickable)
        assertFalse(webView.isFocusable)
        assertFalse(webView.isFocusableInTouchMode)
        assertFalse("Read-only WebView must reject focus requests", webView.requestFocus())

        val downEvent = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        try {
            assertTrue(
                "Read-only WebView must consume touch events",
                webView.dispatchTouchEvent(downEvent),
            )
        } finally {
            downEvent.recycle()
        }
        assertFalse(
            "Read-only unfocused WebView must not process key events",
            webView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)),
        )

        applySharedMediaWebViewInteractivity(webView, canInteract = true)
        assertTrue(webView.isClickable)
        assertTrue(webView.isLongClickable)
        assertTrue(webView.isFocusable)
        assertTrue(webView.isFocusableInTouchMode)
    }

    @Test
    fun shouldOverrideUrlLoadingBlocksMainFrameNavigationWhenCanInteractIsFalse() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val webView = WebView(app)
        var canInteract = false
        val errors = mutableListOf<SharedMediaStatus>()
        val forwarded = mutableListOf<String>()
        val client = SharedMediaWebViewClient(
            dns = buildTestPublicOnlyDns(),
            canInteractProvider = { canInteract },
            onInterceptNavigation = { url ->
                forwarded += url
                false
            },
            onError = { status -> errors += status },
        )

        assertTrue(
            "Main-frame navigation must be blocked when canInteract is false",
            client.shouldOverrideUrlLoading(webView, fakeRequest("https://public4.example/next", isMainFrame = true)),
        )
        assertTrue(forwarded.isEmpty())
        assertEquals(1, errors.size)
        assertEquals(SharedMediaStatusKind.POLICY_NOTICE, errors.single().kind)
        assertEquals(R.string.world_shared_media_error_navigation_disabled, errors.single().message.resId)

        canInteract = true
        assertFalse(
            "Main-frame navigation must proceed once canInteract is true",
            client.shouldOverrideUrlLoading(webView, fakeRequest("https://public4.example/next", isMainFrame = true)),
        )
        assertEquals(listOf("https://public4.example/next"), forwarded)
    }

    @Test
    fun performSharedMediaHistoryNavigationEnforcesPermsInteractAndSyncsLocationBeforeMoving() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val historyUrls = listOf(
            "https://public4.example/page-1",
            "https://public4.example/page-2",
            "https://public4.example/page-3",
        )
        var currentIndex = 1
        var goBackCalls = 0
        var goForwardCalls = 0

        fun fakeHistoryItem(url: String): WebHistoryItem = object : WebHistoryItem() {
            override fun getUrl(): String = url
            override fun getOriginalUrl(): String = url
            override fun getTitle(): String = url
            override fun getFavicon(): android.graphics.Bitmap? = null
            override fun clone(): WebHistoryItem = this
        }

        val fakeHistory = object : WebBackForwardList() {
            override fun getCurrentItem(): WebHistoryItem = fakeHistoryItem(historyUrls[currentIndex])
            override fun getCurrentIndex(): Int = currentIndex
            override fun getItemAtIndex(index: Int): WebHistoryItem = fakeHistoryItem(historyUrls[index])
            override fun getSize(): Int = historyUrls.size
            override fun clone(): WebBackForwardList = this
        }

        val webView = object : WebView(app) {
            override fun canGoBack(): Boolean = currentIndex > 0
            override fun canGoForward(): Boolean = currentIndex < historyUrls.lastIndex
            override fun copyBackForwardList(): WebBackForwardList = fakeHistory
            override fun goBack() {
                goBackCalls++
                currentIndex--
            }

            override fun goForward() {
                goForwardCalls++
                currentIndex++
            }
        }

        val validatedUrls = mutableListOf<String>()
        val allowedUrls = mutableListOf<String>()
        val bounceBackUrls = mutableListOf<String>()
        val notices = mutableListOf<SharedMediaStatus>()

        // Denied when canInteract is false even if canNavigate is true.
        performSharedMediaHistoryNavigation(
            steps = -1,
            canNavigate = true,
            canInteract = false,
            webView = webView,
            activeUrl = historyUrls[currentIndex],
            onValidateLocation = { url ->
                validatedUrls += url
                MediaNavigateResult.Allowed
            },
            onAllowed = { allowedUrls += it },
            onPolicyNotice = { notices += it },
        )
        assertEquals(0, goBackCalls)
        assertTrue(validatedUrls.isEmpty())
        assertEquals(R.string.world_shared_media_error_navigation_disabled, notices.single().message.resId)

        // BounceBack from session.onMediaLocationChanged blocks WebView.goBack().
        performSharedMediaHistoryNavigation(
            steps = -1,
            canNavigate = true,
            canInteract = true,
            webView = webView,
            activeUrl = historyUrls[currentIndex],
            onValidateLocation = { url ->
                validatedUrls += url
                MediaNavigateResult.BounceBack("https://public4.example/home")
            },
            onBounceBack = { bounceBackUrls += it },
        )
        assertEquals(0, goBackCalls)
        assertEquals(listOf("https://public4.example/page-1"), validatedUrls)
        assertEquals(listOf("https://public4.example/home"), bounceBackUrls)

        // Allowed back navigation validates target URL and calls WebView.goBack().
        performSharedMediaHistoryNavigation(
            steps = -1,
            canNavigate = true,
            canInteract = true,
            webView = webView,
            activeUrl = historyUrls[currentIndex],
            onValidateLocation = { url ->
                validatedUrls += url
                MediaNavigateResult.Allowed
            },
            onAllowed = { allowedUrls += it },
        )
        assertEquals(1, goBackCalls)
        assertEquals(0, currentIndex)
        assertEquals(listOf("https://public4.example/page-1"), allowedUrls)

        // Allowed forward navigation validates target URL and calls WebView.goForward().
        performSharedMediaHistoryNavigation(
            steps = 1,
            canNavigate = true,
            canInteract = true,
            webView = webView,
            activeUrl = historyUrls[currentIndex],
            onValidateLocation = { url ->
                validatedUrls += url
                MediaNavigateResult.Allowed
            },
            onAllowed = { allowedUrls += it },
        )
        assertEquals(1, goForwardCalls)
        assertEquals(1, currentIndex)
        assertEquals(listOf("https://public4.example/page-1", "https://public4.example/page-2"), allowedUrls)
    }
}
