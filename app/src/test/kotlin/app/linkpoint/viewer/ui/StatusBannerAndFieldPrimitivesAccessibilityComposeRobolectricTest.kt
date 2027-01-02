package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.ContactSheetComposer
import app.linkpoint.viewer.world.ContactSheetTile
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class StatusBannerAndFieldPrimitivesAccessibilityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w480dp-h1400dp")
    fun contactSheetStudioPopulatesPoliteInlineStatusAcrossQuotingQuotedAndUploading() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, rig.captureRailAnchorPose())
        val tiles = plan.angles.map { angle ->
            val bmp = createBitmap(64, 80, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.rgb(200, 210, 220))
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
        }
        val quoteGate = CompletableDeferred<AssetUploadQuote>()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ContactSheetStudioSheet(
                        host = host,
                        tiles = tiles,
                        preset = TurnaroundPreset.LOOKBOOK_4,
                        studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                        snapshotMetadata = SnapshotMetadata(regionName = "Studio"),
                        selectedFormat = SnapshotFormat.PNG,
                        onDismiss = {},
                        quoteProviderOverride = { _, _ -> quoteGate.await() },
                    )
                }
            }
            composeRule.waitForIdle()

            // Click Upload -> enters EncodingAndQuoting and announces politely
            val _ = composeRule.onNodeWithTag("contact_sheet_upload_sl")
                .performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("contact_sheet_inline_status")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

            // Complete quote with L$10 fee -> announces fee politely
            val _ = quoteGate.complete(
                AssetUploadQuote(
                    assetType = "texture",
                    inventoryType = "texture",
                    assetTypeCode = 0,
                    invTypeCode = 0,
                    folderId = UUID(0L, 0L),
                    name = "Contact Sheet",
                    description = "Lookbook",
                    nextOwnerMask = 0,
                    uploaderUrl = "https://example.invalid/upload",
                    uploadPrice = 10,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                runCatching {
                    composeRule.onNodeWithTag("contact_sheet_inline_status")
                        .assertTextContains("L$10", substring = true)
                    true
                }.getOrDefault(false)
            }
            val _ = composeRule.onNodeWithTag("contact_sheet_inline_status")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        } finally {
            quoteGate.cancel()
            ContactSheetComposer.recycleTiles(tiles)
        }
    }
}
