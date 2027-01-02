package app.linkpoint.viewer.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.TextFieldValue
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedTextFieldAccessibilityComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun accessibilityLabelPersistsBeforeAndAfterTextEntry() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var text by remember { mutableStateOf("") }
                ThemedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("Message Local Chat") },
                    accessibilityLabel = "Message Local Chat",
                    modifier = Modifier.testTag("composer_field"),
                )
            }
        }

        val beforeNode = composeRule.onNodeWithTag("composer_field").fetchSemanticsNode()
        assertEquals(
            listOf("Message Local Chat"),
            beforeNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        composeRule.onNodeWithTag("composer_field").performTextInput("Hello world")
        composeRule.waitForIdle()

        val afterNode = composeRule.onNodeWithTag("composer_field").fetchSemanticsNode()
        assertEquals(
            listOf("Message Local Chat"),
            afterNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun persistentLabelRemainsVisibleBeforeAndAfterTextEntry() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var query by remember { mutableStateOf("") }
                ThemedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Filter landmarks") },
                    singleLine = true,
                    modifier = Modifier.testTag("filter_field"),
                )
            }
        }

        val _ = composeRule.onNodeWithText("Filter landmarks").assertIsDisplayed()
        composeRule.onNodeWithTag("filter_field").performTextInput("Ahern")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Filter landmarks").assertIsDisplayed()
    }

    @Test
    fun blankAccessibilityLabelDoesNotAttachContentDescription() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var value by remember { mutableStateOf("") }
                ThemedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("Region") },
                    accessibilityLabel = "   ",
                    modifier = Modifier.testTag("region_field"),
                )
            }
        }

        val node = composeRule.onNodeWithTag("region_field").fetchSemanticsNode()
        assertNull(node.config.getOrNull(SemanticsProperties.ContentDescription))
    }

    @Test
    fun textFieldValueOverloadPreservesAccessibilityLabelAndErrorSemantics() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var value by remember { mutableStateOf(TextFieldValue("")) }
                ThemedTextField(
                    value = value,
                    onValueChange = { value = it },
                    placeholder = { Text("Enter script name") },
                    accessibilityLabel = "Script name",
                    errorMessage = "Script name is required",
                    modifier = Modifier.testTag("script_name_field"),
                )
            }
        }

        val beforeNode = composeRule.onNodeWithTag("script_name_field").fetchSemanticsNode()
        assertEquals(
            listOf("Script name"),
            beforeNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(
            "Script name is required",
            beforeNode.config.getOrNull(SemanticsProperties.Error),
        )
        val _ = composeRule.onNodeWithText("Script name is required").assertIsDisplayed()

        composeRule.onNodeWithTag("script_name_field").performTextInput("main.lsl")
        composeRule.waitForIdle()

        val afterNode = composeRule.onNodeWithTag("script_name_field").fetchSemanticsNode()
        assertEquals(
            listOf("Script name"),
            afterNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(
            "Script name is required",
            afterNode.config.getOrNull(SemanticsProperties.Error),
        )
    }

    @Test
    fun stringOverloadErrorMessageExposesErrorSemanticsAndPoliteLiveRegion() {
        var errorText by mutableStateOf<String?>("Passphrases do not match.")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var value by remember { mutableStateOf("secret") }
                ThemedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("Confirm Passphrase") },
                    isError = errorText != null,
                    errorMessage = errorText,
                    modifier = Modifier.testTag("confirm_passphrase_field"),
                )
            }
        }

        val errorFieldNode = composeRule.onNodeWithTag("confirm_passphrase_field").fetchSemanticsNode()
        assertEquals(
            "Passphrases do not match.",
            errorFieldNode.config.getOrNull(SemanticsProperties.Error),
        )
        val liveRegionNode = composeRule
            .onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Polite,
            liveRegionNode.config.getOrNull(SemanticsProperties.LiveRegion),
        )

        composeRule.runOnIdle { errorText = null }
        composeRule.waitForIdle()

        val clearedFieldNode = composeRule.onNodeWithTag("confirm_passphrase_field").fetchSemanticsNode()
        assertNull(clearedFieldNode.config.getOrNull(SemanticsProperties.Error))
    }

    @Test
    fun customSupportingTextWithErrorMessagePreservesTagAndPoliteLiveRegion() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var value by remember { mutableStateOf("") }
                ThemedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("Landmark name") },
                    isError = true,
                    errorMessage = "Landmark name cannot be empty.",
                    supportingText = {
                        Text(
                            text = "Landmark name cannot be empty.",
                            modifier = Modifier.testTag("custom_error_tag"),
                        )
                    },
                    modifier = Modifier.testTag("landmark_name_field"),
                )
            }
        }

        val fieldNode = composeRule.onNodeWithTag("landmark_name_field").fetchSemanticsNode()
        assertEquals(
            "Landmark name cannot be empty.",
            fieldNode.config.getOrNull(SemanticsProperties.Error),
        )
        val _ = composeRule.onNodeWithTag("custom_error_tag", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule
            .onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
    }
}
