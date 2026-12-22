package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.AppearanceBottomSheet
import app.linkpoint.viewer.ui.LoginCardShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CardStyleRuleHairlineComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedCardInSwissGridUses2dpHorizontalPaddingAndPreservesExplicitOverride() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                ThemedCard(
                    modifier = Modifier
                        .width(200.dp)
                        .testTag("swiss_default_card"),
                ) {
                    Text(
                        text = "Swiss Grid Body",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("swiss_default_card_text"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("swiss_default_card").getUnclippedBoundsInRoot()
        val textBounds = composeRule.onNodeWithTag("swiss_default_card_text").getUnclippedBoundsInRoot()
        val horizontalInsetStart = textBounds.left - cardBounds.left
        val horizontalInsetEnd = cardBounds.right - textBounds.right

        assertEquals(2f, horizontalInsetStart.value, 1f)
        assertEquals(2f, horizontalInsetEnd.value, 1f)
    }

    @Test
    fun themedCardInSwissGridRespectsExplicitContentPadding() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                ThemedCard(
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .width(200.dp)
                        .testTag("swiss_explicit_card"),
                ) {
                    Text(
                        text = "Explicit Padding",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("swiss_explicit_card_text"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("swiss_explicit_card").getUnclippedBoundsInRoot()
        val textBounds = composeRule.onNodeWithTag("swiss_explicit_card_text").getUnclippedBoundsInRoot()
        val horizontalInsetStart = textBounds.left - cardBounds.left
        val horizontalInsetEnd = cardBounds.right - textBounds.right

        assertEquals(14f, horizontalInsetStart.value, 1f)
        assertEquals(14f, horizontalInsetEnd.value, 1f)
    }

    @Test
    fun loginCardShellInSwissGridRendersHorizontalTopHairlineRuleAboveForm() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                val look = LocalLinkpointLook.current
                LoginCardShell(
                    layout = LayoutPacks.SWISS,
                    look = look,
                    glassEnabled = false,
                    modifier = Modifier
                        .width(300.dp)
                        .testTag("swiss_login_shell"),
                ) {
                    Text(
                        text = "Login Form Field",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("swiss_login_form_field"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val ruleNode = composeRule.onNodeWithTag("login_card_shell_top_rule")
        val _ = ruleNode.assertIsDisplayed()
        val _ = ruleNode.assertWidthIsEqualTo(300.dp)
        val _ = ruleNode.assertHeightIsEqualTo(1.dp)

        val ruleBounds = ruleNode.getUnclippedBoundsInRoot()
        val formBounds = composeRule.onNodeWithTag("swiss_login_form_field").getUnclippedBoundsInRoot()
        assertTrue(
            "Top hairline rule must sit above the login form content",
            ruleBounds.bottom <= formBounds.top,
        )
        assertTrue(
            "Form content must align near left edge (2dp) rather than offset by a 3dp+12dp left bar",
            (formBounds.left - ruleBounds.left).value <= 4f,
        )
    }

    @Test
    fun appearancePickerLivePreviewInSwissGridRendersHorizontalTopHairlineRule() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        app.host.setLayout(LayoutPacks.SWISS.key)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val cardNode = composeRule.onNodeWithTag("appearance_live_preview_card")
        val ruleNode = composeRule.onNodeWithTag("appearance_live_preview_top_rule")
        val _ = cardNode.assertIsDisplayed()
        val _ = ruleNode.assertIsDisplayed()

        val cardBounds = cardNode.getUnclippedBoundsInRoot()
        val ruleBounds = ruleNode.getUnclippedBoundsInRoot()
        assertEquals(1f, ruleBounds.height.value, 0.5f)
        assertEquals(cardBounds.width.value, ruleBounds.width.value, 1f)
        assertEquals(cardBounds.top.value, ruleBounds.top.value, 1f)
    }
}
