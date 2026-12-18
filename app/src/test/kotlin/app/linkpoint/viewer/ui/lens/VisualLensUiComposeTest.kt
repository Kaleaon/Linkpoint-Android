package app.linkpoint.viewer.ui.lens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.login.Grid
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerUriRouteTarget
import app.linkpoint.viewer.ViewerUriRouter
import app.linkpoint.viewer.lens.VisualLensActionItem
import app.linkpoint.viewer.lens.VisualLensFallbackReason
import app.linkpoint.viewer.lens.VisualLensLinkExtractor
import app.linkpoint.viewer.lens.VisualLensScanResult
import app.linkpoint.viewer.lens.VisualLensSourceKind
import app.linkpoint.viewer.lens.VisualLensTranslationState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.PhototoolsCaptureMode
import app.linkpoint.viewer.ui.PhototoolsDrawer
import app.linkpoint.viewer.ui.WorldActionSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w480dp-h1400dp", application = TestLinkpointApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VisualLensUiComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldActionSheet_displaysScanSignChipAndInvokesCallbackForTappedPrim() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val obj = SimObject(
            localId = 42L,
            fullId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
            position = Vec3(128f, 128f, 25f),
        )
        val hit = PickHit(
            obj = obj,
            distance = 3f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 1,
            uv = Vec3(0.5f, 0.5f, 0f),
            isAvatar = false,
            fullId = obj.fullId,
        )
        var scannedHit: PickHit? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onScanSign = { scannedHit = it },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("world_action_scan_sign").assertIsDisplayed().performClick()
        assertEquals(hit, scannedHit)
    }

    @Test
    fun phototoolsDrawer_switchesToLensModeAndTriggersOpenVisualLens() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var captureMode by mutableStateOf(PhototoolsCaptureMode.PHOTO)
        var lensOpened = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                    captureMode = captureMode,
                    onSelectCaptureMode = { captureMode = it },
                    onOpenVisualLens = { lensOpened += 1 },
                )
            }
        }

        composeRule.onNodeWithTag("phototools_mode_lens").assertIsDisplayed().performClick()
        assertEquals(PhototoolsCaptureMode.LENS, captureMode)
        composeRule.onNodeWithTag("phototools_lens_caption").assertIsDisplayed()
        composeRule.onNodeWithTag("phototools_lens_capture").assertIsDisplayed().performClick()
        assertEquals(1, lensOpened)
    }

    @Test
    fun visualLensSheet_routesLinksThroughViewerUriRouterAndHandlesTranslationAndSourceSwitch() {
        val routedTeleports = mutableListOf<SlurlDestination>()
        val routedWebCautions = mutableListOf<Triple<String, String, String?>>()
        val router = ViewerUriRouter(
            object : ViewerUriRouteTarget {
                override val isConnected: Boolean = true
                override val customGrids: List<Grid> = emptyList()
                override fun onDisconnectedTeleport(destination: SlurlDestination, resolvedGridKey: String?) = Unit
                override fun onConfirmTeleport(destination: SlurlDestination) {
                    routedTeleports += destination
                }
                override fun onOpenWorldMap(destination: SlurlDestination) = Unit
                override fun onOpenProfile(agentId: UUID) = Unit
                override fun onOpenIm(agentId: UUID) = Unit
                override fun onOpenGroupProfile(groupId: UUID) = Unit
                override fun onOpenGroupChat(groupId: UUID) = Unit
                override fun onOpenParcelInfo(parcelId: UUID) = Unit
                override fun onConfirmChatCommand(channel: Int, message: String) = Unit
                override fun onOpenWebUrlCaution(url: String, host: String, sourceLabel: String?) {
                    routedWebCautions += Triple(url, host, sourceLabel)
                }
                override fun onRecordBreadcrumb(category: String, message: String) = Unit
            },
        )

        val ocrText = "Bienvenidos a secondlife://Ahern/128/128/25 y https://example.org/info"
        val actions = VisualLensLinkExtractor.extractActions(ocrText, emptyList())
        val result = VisualLensScanResult(
            extractedText = ocrText,
            qrPayloads = emptyList(),
            actionItems = actions,
            sourceKind = VisualLensSourceKind.PRIM_TEXTURE,
            fallbackReason = VisualLensFallbackReason.NONE,
        )

        var translationState by mutableStateOf<VisualLensTranslationState>(VisualLensTranslationState.Idle)
        var switchedToCrop = 0
        var downloadConfirmed = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VisualLensSheet(
                    title = "Storefront Sign",
                    scanning = false,
                    scanResult = result,
                    translationState = translationState,
                    canSwitchToPrimTexture = true,
                    statusMessage = null,
                    onSwitchToViewportCrop = { switchedToCrop += 1 },
                    onSwitchToPrimTexture = {},
                    onActionItemClick = { item ->
                        if (item is VisualLensActionItem.ViewerUri) {
                            val _ = router.routeAction(item.action, sourceLabel = "Storefront Sign")
                        }
                    },
                    onCopyText = {},
                    onShareText = {},
                    onTranslate = {
                        translationState = VisualLensTranslationState.ModelDownloadRequired(
                            sourceLanguage = "es",
                            targetLanguage = "en",
                            estimatedSizeMb = 30,
                            isMeteredConnection = true,
                            wifiOnlyEnabled = true,
                            isLowStorage = false,
                        )
                    },
                    onToggleShowOriginal = {
                        val cur = translationState
                        if (cur is VisualLensTranslationState.Translated) {
                            translationState = cur.copy(showingOriginal = !cur.showingOriginal)
                        }
                    },
                    onConfirmModelDownload = {
                        downloadConfirmed += 1
                        translationState = VisualLensTranslationState.Translated(
                            translatedText = "Welcome to secondlife://Ahern/128/128/25 and https://example.org/info",
                            sourceLanguage = "es",
                            targetLanguage = "en",
                            showingOriginal = false,
                        )
                    },
                    onDismiss = {},
                )
            }
        }

        // Verify SLURL and Web URL route safely through ViewerUriRouter confirmation callbacks.
        composeRule.onNodeWithTag("visual_lens_action_0").assertIsDisplayed().performClick()
        assertEquals(1, routedTeleports.size)
        assertEquals("Ahern", routedTeleports.single().region)

        composeRule.onNodeWithTag("visual_lens_action_1").assertIsDisplayed().performClick()
        assertEquals(1, routedWebCautions.size)
        assertEquals("https://example.org/info", routedWebCautions.single().first)
        assertEquals("example.org", routedWebCautions.single().second)

        // Verify source switch button works.
        composeRule.onNodeWithTag("visual_lens_source_crop").assertIsDisplayed().performClick()
        assertEquals(1, switchedToCrop)

        // Verify Translate surfaces model download prompt, then confirms and preserves embedded URIs.
        composeRule.onNodeWithTag("visual_lens_translate").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("visual_lens_model_download_prompt").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("visual_lens_model_download_confirm").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, downloadConfirmed)

        composeRule.onNodeWithTag("visual_lens_translated_badge").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("visual_lens_extracted_text")
            .performScrollTo()
            .assertTextContains("Welcome to secondlife://Ahern/128/128/25 and https://example.org/info")

        // Verify toggling back to original text.
        composeRule.onNodeWithTag("visual_lens_toggle_translation").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("visual_lens_extracted_text")
            .performScrollTo()
            .assertTextContains(ocrText)
        assertNotNull(SlurlParser.parseAction("secondlife://Ahern/128/128/25"))
        assertTrue(actions.size == 2)
    }
}
