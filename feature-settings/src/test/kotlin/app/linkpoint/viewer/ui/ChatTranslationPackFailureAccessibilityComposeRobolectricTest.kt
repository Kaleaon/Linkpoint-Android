package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.LanguagePackDownloadState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatTranslationPackFailureAccessibilityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun offlineLanguagePackFailureRendersAssertiveInlineStatusBanner() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineLanguagePacksSheet(
                    downloadedModels = emptySet(),
                    packStates = mapOf(
                        "es" to LanguagePackDownloadState.Failed(
                            languageCode = "es",
                            message = "Network unreachable while downloading pack.",
                        ),
                    ),
                    onDownload = {},
                    onDelete = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("offline_packs_search_input").performTextInput("Spanish")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_pack_error_es")
            .assertIsDisplayed()
            .assertTextContains("Network unreachable while downloading pack.", substring = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
    }
}
