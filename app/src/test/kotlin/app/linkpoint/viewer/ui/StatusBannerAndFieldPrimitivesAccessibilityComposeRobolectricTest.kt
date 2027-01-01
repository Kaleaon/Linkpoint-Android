package app.linkpoint.viewer.ui

import android.content.Context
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
import androidx.compose.ui.test.performTextInput
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.firebase.FirebaseAccountError
import app.linkpoint.viewer.firebase.FirebaseAccountRepository
import app.linkpoint.viewer.firebase.FirebaseAccountResult
import app.linkpoint.viewer.firebase.FirebaseAccountUser
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.ContactSheetComposer
import app.linkpoint.viewer.world.ContactSheetTile
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import androidx.compose.ui.graphics.Color as ComposeColor

@RunWith(RobolectricTestRunner::class)
class StatusBannerAndFieldPrimitivesAccessibilityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeFirebaseAccountRepository(
        initialUser: FirebaseAccountUser? = null,
        var signInResult: FirebaseAccountResult = FirebaseAccountResult.Failure(FirebaseAccountError.INVALID_EMAIL),
        var createResult: FirebaseAccountResult = FirebaseAccountResult.Failure(FirebaseAccountError.WEAK_PASSWORD),
    ) : FirebaseAccountRepository {
        override val isConfigured: Boolean = true
        val authFlow = MutableStateFlow(initialUser)

        override fun authState(): Flow<FirebaseAccountUser?> = authFlow

        override suspend fun signInWithEmail(email: String, password: String): FirebaseAccountResult = signInResult

        override suspend fun createAccountWithEmail(email: String, password: String): FirebaseAccountResult = createResult

        override suspend fun signInWithGoogle(activityContext: Context): FirebaseAccountResult = signInResult

        override suspend fun signOut() {
            authFlow.value = null
        }
    }

    @Test
    fun firebaseAccountPanelExposesAssertiveErrorBannerFieldErrorsAndPoliteSignedInStatus() {
        val repo = FakeFirebaseAccountRepository()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                FirebaseAccountSettingsPanel(
                    accentColor = ComposeColor.Cyan,
                    collapsible = false,
                    expanded = true,
                    onToggleExpanded = null,
                    collapseToggleTestTag = null,
                    repository = repo,
                )
            }
        }
        composeRule.waitForIdle()

        // Trigger INVALID_EMAIL -> assertive banner + email field SemanticsProperties.Error
        composeRule.onNodeWithTag("settings_firebase_account_email").performTextInput("bad-email")
        val _ = composeRule.onNodeWithTag("settings_firebase_account_sign_in").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_firebase_account_error")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("settings_firebase_account_email")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        val _ = composeRule.onNodeWithTag("settings_firebase_account_password")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))

        // Trigger WEAK_PASSWORD -> assertive banner + password field SemanticsProperties.Error
        val _ = composeRule.onNodeWithTag("settings_firebase_account_create").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_firebase_account_error")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("settings_firebase_account_password")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        val _ = composeRule.onNodeWithTag("settings_firebase_account_email")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))

        // Transition to signed-in -> polite status banner
        repo.authFlow.value = FirebaseAccountUser(
            uid = "uid-1",
            email = "resident@example.com",
            displayName = "Resident",
            photoUrl = null,
            providerIds = listOf("password"),
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_firebase_account_signed_in")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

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
