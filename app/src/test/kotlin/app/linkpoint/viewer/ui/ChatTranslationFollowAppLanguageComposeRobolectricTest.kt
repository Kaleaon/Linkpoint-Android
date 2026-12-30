package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatTranslationFollowAppLanguageComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun translationTargetLanguageSheetShowsAndInvokesFollowAppLanguageOption() {
        var followClicked = false
        var selectedCode: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                TranslationTargetLanguageSheet(
                    selectedCode = "en",
                    onSelect = { selectedCode = it },
                    onDismiss = {},
                    followsAppLanguage = true,
                    onSelectFollowAppLanguage = { followClicked = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("translation_lang_option_follow_app")
            .assertIsDisplayed()
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("translation_lang_option_follow_app").performClick()
        assertTrue(followClicked)

        composeRule.onNodeWithTag("translation_language_search_input").performTextInput("Spanish")
        val _ = composeRule.onNodeWithTag("translation_lang_option_es")
            .assertIsDisplayed()
            .assertIsNotSelected()
            .performClick()
        assertEquals("es", selectedCode)
    }

    @Test
    fun translationTargetLanguageSheetOmitsFollowAppLanguageWhenCallbackIsNull() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                TranslationTargetLanguageSheet(
                    selectedCode = "es",
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("translation_lang_option_follow_app").assertDoesNotExist()
    }
}
