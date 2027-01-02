package app.linkpoint.viewer.ui

import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.AccountMaturityState
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GridSearchWebSearchComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun fakeRequest(
        url: String,
        isMainFrame: Boolean = false,
        userGesture: Boolean = false,
    ): WebResourceRequest = object : WebResourceRequest {
        override fun getUrl(): Uri = url.toUri()
        override fun isForMainFrame(): Boolean = isMainFrame
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = userGesture
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findWebView(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    @Suppress("UNCHECKED_CAST")
    private fun setAccountMaturity(host: ViewerHost, state: AccountMaturityState) {
        val worldStateField = host.session.javaClass.getDeclaredField("worldState").apply { isAccessible = true }
        val worldState = worldStateField.get(host.session)
        val maturityField = worldState.javaClass.getDeclaredField("_accountMaturity").apply { isAccessible = true }
        val flow = maturityField.get(worldState) as MutableStateFlow<AccountMaturityState>
        flow.value = state
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun selectGridAndAwaitCacheIdle(host: ViewerHost, gridKey: String) {
        host.selectActiveGrid(gridKey)
        runBlocking {
            val scheduler = TestCoroutineScheduler()
            val idle = async(StandardTestDispatcher(scheduler)) {
                host.awaitGridCacheIdle()
            }
            try {
                composeRule.waitUntil(timeoutMillis = 10_000L) {
                    scheduler.runCurrent()
                    shadowOf(Looper.getMainLooper()).idle()
                    scheduler.runCurrent()
                    idle.isCompleted
                }
                idle.await()
            } finally {
                idle.cancel()
                scheduler.runCurrent()
            }
        }
    }

    @Test
    fun webSubViewWidthPolicyUsesFullWorkspaceOnlyWhenSearchUrlExists() {
        assertEquals(
            PanelContentWidthPolicy.FULL_WORKSPACE,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_SEARCH,
                activeSubView = "web",
                hasSearchWebUrl = true,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_SEARCH,
                activeSubView = "web",
                hasSearchWebUrl = false,
            ),
        )
    }

    @Test
    fun webTabSubmitsEncodedClampedQueryAndEnforcesSlurlGestureAndSecurityRules() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousMaturity = host.session.accountMaturity.value
        val previousGrid = host.activeGrid.value.key
        host.pendingTeleportPrompt.value = null
        selectGridAndAwaitCacheIdle(host, Grid.AGNI.key)
        setAccountMaturity(host, AccountMaturityState(current = MaturityRating.GENERAL))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "web")

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    GridSearchScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("grid_search_web_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("grid_search_web_header").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("grid_search_web_webview").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("grid_search_web_back")
                .assertIsDisplayed()
                .assertIsNotEnabled()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("grid_search_web_reload")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("grid_search_web_submit")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)

            // Maturity chips M and A must be disabled for a General-only account.
            val _ = composeRule.onNodeWithTag("grid_search_web_maturity_g").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("grid_search_web_maturity_m").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("grid_search_web_maturity_a").assertIsNotEnabled()

            // Enter a query, select Places category, and submit.
            composeRule.onNodeWithTag("grid_search_web_input").performTextInput("live jazz")
            val _ = composeRule.onNodeWithTag("grid_search_web_category_places").performClick()
            val _ = composeRule.onNodeWithTag("grid_search_web_submit").performClick()
            composeRule.waitForIdle()

            val webView = findWebView(composeRule.activity.window.decorView)
            assertNotNull("Expected WebSearchPane to mount a WebView", webView)
            val loadedUrl = shadowOf(webView).lastLoadedUrl
            assertEquals(
                "https://search.secondlife.com/?query_term=live+jazz&collection_chosen=places&maturity=g",
                loadedUrl,
            )
            assertFalse("Web search must not trigger UDP directory search", host.session.gridSearch.value.searching)
            assertEquals(GridSearchState(), host.session.gridSearch.value)

            val client = shadowOf(webView).webViewClient
            assertNotNull("Expected SlurlWebView to attach a WebViewClient", client)

            // Security: block non-HTTPS, userinfo, and private-IP navigations and subresources.
            val blockedTargets = listOf(
                "http://search.secondlife.com/?query_term=jazz",
                "https://user:pass@search.secondlife.com/",
                "https://127.0.0.1:8443/probe",
                "https://169.254.169.254/latest/meta-data/",
                "https://192.168.1.1/admin",
            )
            for (target in blockedTargets) {
                assertTrue(
                    "Expected shouldOverrideUrlLoading to block $target",
                    client.shouldOverrideUrlLoading(webView, fakeRequest(target, isMainFrame = true, userGesture = true)),
                )
                val intercepted = client.shouldInterceptRequest(webView, fakeRequest(target))
                assertNotNull("Expected shouldInterceptRequest to return 403 for $target", intercepted)
                assertEquals(403, intercepted?.statusCode)
            }

            // SLURL routing: only main-frame user gestures open host.pendingTeleportPrompt.
            val slurl = "secondlife://JazzHaven/128/140/24"
            composeRule.runOnIdle {
                assertTrue(client.shouldOverrideUrlLoading(webView, fakeRequest(slurl, isMainFrame = true, userGesture = false)))
                assertTrue(client.shouldOverrideUrlLoading(webView, fakeRequest(slurl, isMainFrame = false, userGesture = true)))
                assertNull("Non-gesture or sub-frame SLURL must not open teleport prompt", host.pendingTeleportPrompt.value)

                assertTrue(client.shouldOverrideUrlLoading(webView, fakeRequest(slurl, isMainFrame = true, userGesture = true)))
                assertEquals("JazzHaven", host.pendingTeleportPrompt.value?.region)
                assertEquals(128, host.pendingTeleportPrompt.value?.x)
                assertEquals(140, host.pendingTeleportPrompt.value?.y)
                assertEquals(24, host.pendingTeleportPrompt.value?.z)
            }
        } finally {
            host.pendingTeleportPrompt.value = null
            setAccountMaturity(host, previousMaturity)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
            selectGridAndAwaitCacheIdle(host, previousGrid)
        }
    }

    @Test
    fun webTabRendersEmptyStateOnLocalGridAndSwitchesToPlaces() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousGrid = host.activeGrid.value.key
        selectGridAndAwaitCacheIdle(host, Grid.LOCAL.key)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "web")

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    GridSearchScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("grid_search_web_empty_state").assertIsDisplayed()
            composeRule.onNodeWithTag("grid_search_web_pane").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("grid_search_web_switch_places")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()

            assertEquals("places", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_SEARCH))
            val _ = composeRule.onNodeWithTag("grid_search_input").assertIsDisplayed()
        } finally {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
            selectGridAndAwaitCacheIdle(host, previousGrid)
        }
    }
}
