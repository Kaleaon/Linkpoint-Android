package app.linkpoint.viewer.ui

import android.content.ClipboardManager
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.FlickrConsumerCredentials
import app.linkpoint.core.net.FlickrOAuthToken
import app.linkpoint.core.net.FlickrRequestToken
import app.linkpoint.core.net.FlickrSafetyLevel
import app.linkpoint.core.net.FlickrUnauthorizedException
import app.linkpoint.core.net.FlickrUploadRequest
import app.linkpoint.core.net.FlickrUploadResult
import app.linkpoint.viewer.FlickrOAuthCallback
import app.linkpoint.viewer.FlickrOAuthCallbackBus
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.FlickrAccountStore
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotFramingMode
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotOutfitCredit
import app.linkpoint.viewer.world.SnapshotResolution
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SnapshotFlickrComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeFlickrBridge(
        private val consumerCredentials: FlickrConsumerCredentials = FlickrConsumerCredentials("test-key", "test-secret"),
        var onUpload: suspend (FlickrConsumerCredentials, FlickrOAuthToken, ByteArray, FlickrUploadRequest) -> FlickrUploadResult =
            { _, _, _, _ ->
                FlickrUploadResult(
                    photoId = "53910421882",
                    photoUrl = "https://www.flickr.com/photos/12345678%40N00/53910421882/",
                )
            },
    ) : SnapshotFlickrBridge {
        var launchedUrl: String? = null
        var lastVerifier: String? = null
        var lastUploadRequest: FlickrUploadRequest? = null
        var lastUploadBytes: ByteArray? = null

        override fun buildConsumerCredentials(): FlickrConsumerCredentials = consumerCredentials

        override suspend fun requestToken(
            consumer: FlickrConsumerCredentials,
            callbackUri: String,
        ): FlickrRequestToken = FlickrRequestToken(
            token = "req-token-1",
            tokenSecret = "req-secret-1",
            authorizeUrl = "https://www.flickr.com/services/oauth/authorize?oauth_token=req-token-1&perms=write",
        )

        override suspend fun exchangeAccessToken(
            consumer: FlickrConsumerCredentials,
            requestToken: String,
            requestTokenSecret: String,
            verifier: String,
        ): FlickrOAuthToken {
            lastVerifier = verifier
            return FlickrOAuthToken(
                accessToken = "acc-token-1",
                accessTokenSecret = "acc-secret-1",
                username = "AriaLens",
                userNsid = "12345678@N00",
            )
        }

        override suspend fun uploadPhoto(
            consumer: FlickrConsumerCredentials,
            token: FlickrOAuthToken,
            photoBytes: ByteArray,
            request: FlickrUploadRequest,
        ): FlickrUploadResult {
            lastUploadBytes = photoBytes
            lastUploadRequest = request
            return onUpload(consumer, token, photoBytes, request)
        }

        override fun launchBrowser(authorizeUrl: String): Boolean {
            launchedUrl = authorizeUrl
            return true
        }
    }

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        FlickrAccountStore.disconnect(app.host.prefs)
        FlickrAccountStore.clearCustomConsumerCredentials(app.host.prefs)
        FlickrAccountStore.saveDefaultSafetyLevel(app.host.prefs, FlickrSafetyLevel.SAFE)
        FlickrAccountStore.saveDefaultIncludeLocation(app.host.prefs, true)
        FlickrOAuthCallbackBus.clear()
    }

    @After
    fun tearDown() {
        FlickrOAuthCallbackBus.clear()
    }

    @Test
    fun unlinkedStateConnectsViaDeepLinkAndDisconnectClearsSecretStore() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val bridge = FakeFlickrBridge()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnapshotFlickrBridge provides bridge) {
                        SnapshotPreviewSheet(
                            host = app.host,
                            rawBitmap = bitmap,
                            selectedFormat = SnapshotFormat.PNG,
                            selectedResolution = SnapshotResolution.NATIVE,
                            hideHudBeforeCapture = false,
                            retaking = false,
                            onSelectFormat = {},
                            onSelectResolution = {},
                            onHideHudBeforeCaptureChange = {},
                            onRetake = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Flickr chip is shown alongside existing destinations
            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_profile_feed").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_postcard").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_flickr").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_inventory").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_device").performScrollTo().assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_flickr").performScrollTo().performClick()
            composeRule.waitForIdle()

            // Unlinked card shown and Post to Flickr is disabled
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_unlinked_card").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_post_flickr").performScrollTo().assertIsNotEnabled()

            // Tap Connect Flickr -> opens authorize URL
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_connect").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) { bridge.launchedUrl != null }
            assertEquals(
                "https://www.flickr.com/services/oauth/authorize?oauth_token=req-token-1&perms=write",
                bridge.launchedUrl,
            )

            // Deliver deep-link callback
            FlickrOAuthCallbackBus.deliver(
                FlickrOAuthCallback(oauthToken = "req-token-1", oauthVerifier = "111-222-333"),
            )

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_connected_handle")
                        .performScrollTo()
                        .assertTextContains("@AriaLens", substring = true)
                    true
                }.getOrDefault(false)
            }
            assertEquals("111-222-333", bridge.lastVerifier)
            assertNotNull(FlickrAccountStore.loadAccount(app.host.prefs))
            val _ = composeRule.onNodeWithTag("snapshot_preview_post_flickr").performScrollTo().assertIsEnabled()

            // Disconnect removes stored credentials
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_disconnect").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertNull(FlickrAccountStore.loadAccount(app.host.prefs))
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_unlinked_card").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_post_flickr").performScrollTo().assertIsNotEnabled()
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun manualVerifierFallbackLinksAccountAndUploadsWithSafetyRatingAndLocationGating() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val bridge = FakeFlickrBridge()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnapshotFlickrBridge provides bridge) {
                        SnapshotPreviewSheet(
                            host = app.host,
                            rawBitmap = bitmap,
                            selectedFormat = SnapshotFormat.PNG,
                            selectedResolution = SnapshotResolution.NATIVE,
                            hideHudBeforeCapture = false,
                            retaking = false,
                            onSelectFormat = {},
                            onSelectResolution = {},
                            onHideHudBeforeCaptureChange = {},
                            onRetake = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_flickr").performScrollTo().performClick()
            composeRule.waitForIdle()

            // Connect via manual verifier fallback
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_connect").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) { bridge.launchedUrl != null }

            composeRule.onNodeWithTag("snapshot_preview_flickr_verifier_input")
                .performScrollTo()
                .performTextReplacement("987-654-321")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_verify_button").performScrollTo().performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                FlickrAccountStore.loadAccount(app.host.prefs) != null
            }
            assertEquals("987-654-321", bridge.lastVerifier)

            // Fill title, description, tags, select Moderate safety rating, toggle location off
            composeRule.onNodeWithTag("snapshot_preview_flickr_title")
                .performScrollTo()
                .performTextReplacement("Sunset over Bellisseria Pier")
            composeRule.onNodeWithTag("snapshot_preview_flickr_description")
                .performScrollTo()
                .performTextReplacement("Captured in Linkpoint")
            composeRule.onNodeWithTag("snapshot_preview_flickr_tags")
                .performScrollTo()
                .performTextReplacement("secondlife, virtualphotography, sunset")
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_safety_moderate")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_safety_moderate").assertIsSelected()
            assertEquals(FlickrSafetyLevel.MODERATE, FlickrAccountStore.loadDefaultSafetyLevel(app.host.prefs))

            // Toggle location off
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_include_location")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            assertFalse(FlickrAccountStore.loadDefaultIncludeLocation(app.host.prefs))

            val _ = composeRule.onNodeWithTag("snapshot_preview_fee")
                .performScrollTo()
                .assertTextContains("Free", substring = true)

            // Post to Flickr
            val _ = composeRule.onNodeWithTag("snapshot_preview_post_flickr")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) { bridge.lastUploadRequest != null }

            val req = requireNotNull(bridge.lastUploadRequest)
            assertEquals("Sunset over Bellisseria Pier", req.title)
            assertEquals("Captured in Linkpoint", req.description)
            assertEquals("secondlife, virtualphotography, sunset", req.tags)
            assertEquals(FlickrSafetyLevel.MODERATE, req.safetyLevel)
            assertFalse(req.includeLocation)
            assertNull(req.location)

            val bytes = requireNotNull(bridge.lastUploadBytes)
            assertTrue("Expected JPEG SOI bytes", bytes.size > 4)
            assertEquals(0xFF.toByte(), bytes[0])
            assertEquals(0xD8.toByte(), bytes[1])

            // Success confirmation + copy photo link
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_copy_link").performScrollTo().assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_copy_link").performScrollTo().performClick()
            composeRule.waitForIdle()
            val clipboard = app.getSystemService(ClipboardManager::class.java)
            assertEquals(
                "https://www.flickr.com/photos/12345678%40N00/53910421882/",
                clipboard?.primaryClip?.getItemAt(0)?.text?.toString(),
            )
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun unauthorized401ClearsStaleCredentialsAndPromptsReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = FlickrAccountStore.saveAccount(
            app.host.prefs,
            FlickrOAuthToken(
                accessToken = "stale-token",
                accessTokenSecret = "stale-secret",
                username = "AriaLens",
                userNsid = "12345678@N00",
            ),
        )
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val bridge = FakeFlickrBridge(
            onUpload = { _, _, _, _ ->
                throw FlickrUnauthorizedException("Flickr authorization expired (HTTP 401)")
            },
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnapshotFlickrBridge provides bridge) {
                        SnapshotPreviewSheet(
                            host = app.host,
                            rawBitmap = bitmap,
                            selectedFormat = SnapshotFormat.PNG,
                            selectedResolution = SnapshotResolution.NATIVE,
                            hideHudBeforeCapture = false,
                            retaking = false,
                            onSelectFormat = {},
                            onSelectResolution = {},
                            onHideHudBeforeCaptureChange = {},
                            onRetake = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_flickr").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_connected_handle")
                .performScrollTo()
                .assertTextContains("@AriaLens", substring = true)

            val _ = composeRule.onNodeWithTag("snapshot_preview_post_flickr").performScrollTo().performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                FlickrAccountStore.loadAccount(app.host.prefs) == null
            }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_unlinked_card").performScrollTo().assertIsDisplayed()
                    val _ = composeRule.onNodeWithText("Flickr authorization expired", substring = true).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun genericUploadErrorKeepsAccountLinkedForRetry() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = FlickrAccountStore.saveAccount(
            app.host.prefs,
            FlickrOAuthToken(
                accessToken = "valid-token",
                accessTokenSecret = "valid-secret",
                username = "AriaLens",
            ),
        )
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val bridge = FakeFlickrBridge(
            onUpload = { _, _, _, _ -> throw IOException("Temporary Flickr outage") },
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnapshotFlickrBridge provides bridge) {
                        SnapshotPreviewSheet(
                            host = app.host,
                            rawBitmap = bitmap,
                            selectedFormat = SnapshotFormat.PNG,
                            selectedResolution = SnapshotResolution.NATIVE,
                            hideHudBeforeCapture = false,
                            retaking = false,
                            onSelectFormat = {},
                            onSelectResolution = {},
                            onHideHudBeforeCaptureChange = {},
                            onRetake = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_flickr").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_post_flickr").performScrollTo().performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("snapshot_preview_status").performScrollTo().assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            assertNotNull(FlickrAccountStore.loadAccount(app.host.prefs))
            val _ = composeRule.onNodeWithTag("snapshot_preview_post_flickr").performScrollTo().assertIsEnabled()
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun pipUnmountAndRemountRecoversPendingRequestTokenForManualAndDeepLinkAuth() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val bridge = FakeFlickrBridge()
        var isInPip by mutableStateOf(false)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnapshotFlickrBridge provides bridge) {
                        if (!isInPip) {
                            SnapshotPreviewSheet(
                                host = app.host,
                                rawBitmap = bitmap,
                                selectedFormat = SnapshotFormat.PNG,
                                selectedResolution = SnapshotResolution.NATIVE,
                                hideHudBeforeCapture = false,
                                retaking = false,
                                onSelectFormat = {},
                                onSelectResolution = {},
                                onHideHudBeforeCaptureChange = {},
                                onRetake = {},
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_flickr").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertTrue(FlickrOAuthCallbackBus.hasActiveObserver())

            // Start OAuth flow -> pending token is persisted before launching browser
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_connect").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) { bridge.launchedUrl != null }
            assertEquals("req-token-1", FlickrAccountStore.loadPendingRequestToken(app.host.prefs)?.token)

            // Simulate PiP entry unmounting SnapshotPreviewSheet
            isInPip = true
            composeRule.waitForIdle()
            assertFalse(FlickrOAuthCallbackBus.hasActiveObserver())

            // Exit PiP and remount SnapshotPreviewSheet -> manual verifier UI is hydrated from persisted token
            isInPip = false
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_flickr").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertTrue(FlickrOAuthCallbackBus.hasActiveObserver())
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_verifier_input")
                .performScrollTo()
                .assertIsDisplayed()

            // Deep-link callback completes auth cleanly after remount
            FlickrOAuthCallbackBus.deliver(
                FlickrOAuthCallback(oauthToken = "req-token-1", oauthVerifier = "555-666-777"),
            )
            composeRule.waitUntil(timeoutMillis = 5_000) {
                FlickrAccountStore.loadAccount(app.host.prefs) != null
            }
            assertEquals("555-666-777", bridge.lastVerifier)
            assertNull(FlickrAccountStore.loadPendingRequestToken(app.host.prefs))
            assertNull(FlickrOAuthCallbackBus.pendingCallback.value)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun cancelAuthClearsPersistedPendingRequestToken() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val bridge = FakeFlickrBridge()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnapshotFlickrBridge provides bridge) {
                        SnapshotPreviewSheet(
                            host = app.host,
                            rawBitmap = bitmap,
                            selectedFormat = SnapshotFormat.PNG,
                            selectedResolution = SnapshotResolution.NATIVE,
                            hideHudBeforeCapture = false,
                            retaking = false,
                            onSelectFormat = {},
                            onSelectResolution = {},
                            onHideHudBeforeCaptureChange = {},
                            onRetake = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_flickr").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_connect").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) { bridge.launchedUrl != null }
            assertNotNull(FlickrAccountStore.loadPendingRequestToken(app.host.prefs))

            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_cancel_auth").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertNull(FlickrAccountStore.loadPendingRequestToken(app.host.prefs))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun staleOrUnmatchedCallbackConsumesEventAndDisplaysError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val bridge = FakeFlickrBridge()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnapshotFlickrBridge provides bridge) {
                        SnapshotPreviewSheet(
                            host = app.host,
                            rawBitmap = bitmap,
                            selectedFormat = SnapshotFormat.PNG,
                            selectedResolution = SnapshotResolution.NATIVE,
                            hideHudBeforeCapture = false,
                            retaking = false,
                            onSelectFormat = {},
                            onSelectResolution = {},
                            onHideHudBeforeCaptureChange = {},
                            onRetake = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_flickr").performScrollTo().performClick()
            composeRule.waitForIdle()

            // Deliver callback when no pending request token exists
            FlickrOAuthCallbackBus.deliver(
                FlickrOAuthCallback(oauthToken = "stale-token-999", oauthVerifier = "999-888-777"),
            )
            composeRule.waitUntil(timeoutMillis = 5_000) {
                FlickrOAuthCallbackBus.pendingCallback.value == null
            }
            val _ = composeRule.onNodeWithTag("snapshot_preview_status")
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Flickr authorization expired", substring = true)
                .assertIsDisplayed()
            assertNull(bridge.lastVerifier)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun flickrStyleCardInsertsWithoutOverwritingManualNotesAndUploadsCreatorTags() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val bridge = FakeFlickrBridge()
        FlickrAccountStore.saveAccount(
            app.host.prefs,
            FlickrOAuthToken(
                accessToken = "acc-token-2",
                accessTokenSecret = "acc-secret-2",
                username = "AriaLens",
                userNsid = "12345678@N00",
            ),
        )
        val metadata = SnapshotMetadata(
            regionName = "Ahern",
            x = 128,
            y = 128,
            z = 25,
            includeLocation = true,
            includeOutfitCredits = false,
            outfitCredits = listOf(
                SnapshotOutfitCredit(
                    itemName = "Starlight Hair",
                    slot = "Skull",
                    creatorName = "Luna Studio",
                    included = true,
                ),
                SnapshotOutfitCredit(
                    itemName = "Silk Jacket",
                    slot = "Jacket",
                    creatorName = "Vespera",
                    included = true,
                ),
                SnapshotOutfitCredit(
                    itemName = "Private AO HUD",
                    slot = "HUD · Center",
                    creatorName = "HudMaker",
                    isHud = true,
                    included = false,
                ),
            ),
        )

        try {
            var includeOutfitCredits by mutableStateOf(false)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnapshotFlickrBridge provides bridge) {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                        ) {
                            SnapshotPreviewFlickrSection(
                                host = app.host,
                                rawBitmap = bitmap,
                                effectiveResolution = SnapshotResolution.NATIVE,
                                effectiveCustomSize = CustomSnapshotSize(),
                                framingMode = SnapshotFramingMode.CROP,
                                showPostcardBadge = false,
                                is360Panorama = false,
                                deviceTier = DeviceTier.STANDARD,
                                snapshotMetadata = metadata.copy(includeOutfitCredits = includeOutfitCredits),
                                includeLocation = true,
                                onIncludeLocationChange = {},
                                posting = false,
                                onPostingChange = {},
                                onActiveJobChange = {},
                                enabled = true,
                                inlineStatus = null,
                                inlineStatusIsError = false,
                                onInlineStatus = { _, _ -> },
                                onStatusMessage = {},
                                includeOutfitCredits = includeOutfitCredits,
                                onIncludeOutfitCreditsChange = { includeOutfitCredits = it },
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Type manual description and tags first
            composeRule.onNodeWithTag("snapshot_preview_flickr_description")
                .performScrollTo()
                .performTextReplacement("Golden hour by the pier")
            composeRule.onNodeWithTag("snapshot_preview_flickr_tags")
                .performScrollTo()
                .performTextReplacement("secondlife fashion")

            // Insert style card without overwriting manual notes
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_insert_style_card")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            // Toggle include outfit credits and include creator tags, then upload
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_include_outfit_credits")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_flickr_include_creator_tags")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_post_flickr")
                .performScrollTo()
                .performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) { bridge.lastUploadRequest != null }
            val req = bridge.lastUploadRequest!!
            assertTrue(req.description.startsWith("Golden hour by the pier"))
            assertTrue(req.description.contains("Outfit Credits:"))
            assertTrue(req.description.contains("Skull: Starlight Hair by Luna Studio"))
            assertTrue(req.description.contains("Jacket: Silk Jacket by Vespera"))
            assertFalse(req.description.contains("Private AO HUD"))
            // Idempotent: style card appears only once even though inserted and toggled on
            assertEquals(1, req.description.split("Outfit Credits:").size - 1)
            assertTrue(req.tags.contains("secondlife fashion"))
            assertTrue(req.tags.contains("\"Luna Studio\""))
            assertTrue(req.tags.contains("Vespera"))
            assertFalse(req.tags.contains("HudMaker"))
        } finally {
            bitmap.recycle()
        }
    }
}
