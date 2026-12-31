package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.LoginCardShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class CardStyleQuietEditorialComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedCardInPressUsesFlushHorizontalPaddingAnd4dpTopPadding() {
        var resolvedLook: ResolvedLook? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.PRESS) {
                resolvedLook = LocalLinkpointLook.current
                ThemedCard(
                    modifier = Modifier
                        .width(240.dp)
                        .testTag("press_default_card"),
                ) {
                    Text(
                        text = "Press Editorial Body",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("press_default_card_text"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(resolvedLook)
        val cardBounds = composeRule.onNodeWithTag("press_default_card").getUnclippedBoundsInRoot()
        val textBounds = composeRule.onNodeWithTag("press_default_card_text").getUnclippedBoundsInRoot()
        val horizontalInsetStart = textBounds.left - cardBounds.left
        val horizontalInsetEnd = cardBounds.right - textBounds.right
        val topInset = textBounds.top - cardBounds.top
        val bottomInset = cardBounds.bottom - textBounds.bottom

        assertEquals(0f, horizontalInsetStart.value, 0.5f)
        assertEquals(0f, horizontalInsetEnd.value, 0.5f)
        assertEquals(4f, topInset.value, 0.5f)
        assertEquals(
            look.densityTokens.cardContentPadding.calculateBottomPadding().value,
            bottomInset.value,
            0.5f,
        )
    }

    @Test
    fun themedCardInPressRespectsExplicitContentPaddingAndMinTouchTarget() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.PRESS) {
                ThemedCard(
                    onClick = {},
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .width(240.dp)
                        .testTag("press_explicit_card"),
                ) {
                    Text(
                        text = "Explicit Padding",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("press_explicit_card_text"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("press_explicit_card").getUnclippedBoundsInRoot()
        val textBounds = composeRule
            .onNodeWithTag("press_explicit_card_text", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val horizontalInsetStart = textBounds.left - cardBounds.left
        val horizontalInsetEnd = cardBounds.right - textBounds.right

        assertEquals(14f, horizontalInsetStart.value, 1f)
        assertEquals(14f, horizontalInsetEnd.value, 1f)
        assertTrue(
            "Clickable Press ThemedCard must preserve >= 48dp minimum touch target height",
            cardBounds.height >= 48.dp,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun loginCardShellInPressRendersBottomHairlineRuleAndFlushFormAlignment() {
        var resolvedLook: ResolvedLook? = null
        var surfaceBgArgb = 0
        var rootView: View? = null
        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.PRESS) {
                val look = LocalLinkpointLook.current
                resolvedLook = look
                surfaceBgArgb = MaterialTheme.colorScheme.background.toArgb()
                Surface(color = MaterialTheme.colorScheme.background) {
                    LoginCardShell(
                        layout = LayoutPacks.PRESS,
                        look = look,
                        glassEnabled = false,
                        modifier = Modifier
                            .width(300.dp)
                            .testTag("press_login_shell"),
                    ) {
                        Text(
                            text = "Editorial Login Field",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("press_login_form_field"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(resolvedLook)
        val view = requireNotNull(rootView)
        val shellNode = composeRule.onNodeWithTag("press_login_shell")
        val shellBounds = shellNode.getUnclippedBoundsInRoot()
        val formBounds = composeRule.onNodeWithTag("press_login_form_field").getUnclippedBoundsInRoot()

        assertEquals(0f, (formBounds.left - shellBounds.left).value, 0.5f)
        assertEquals(0f, (shellBounds.right - formBounds.right).value, 0.5f)
        assertEquals(look.densityTokens.microSpacing.value, (formBounds.top - shellBounds.top).value, 0.5f)
        assertEquals(
            look.densityTokens.cardContentPadding.calculateBottomPadding().value,
            (shellBounds.bottom - formBounds.bottom).value,
            0.5f,
        )

        val ruleStyle = resolveThemedSurfaceRuleStyle(
            look = look,
            role = ThemedSurfaceRole.CARD,
            useDefaultBorder = true,
            border = null,
            borderColor = null,
            containerColor = look.cardSurface,
        )
        assertEquals(0.dp, ruleStyle.topRuleWidth)
        assertEquals(1.dp, ruleStyle.bottomRuleWidth)
        assertTrue(
            "Press LoginCardShell bottom hairline rule must meet WCAG AA chrome contrast >= 3.0:1",
            ColorContrast.contrastRatio(ruleStyle.ruleColor, look.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
        )

        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val shellRectPx = shellNode.fetchSemanticsNode().boundsInRoot
        val midX = ((shellRectPx.left + shellRectPx.right) / 2f).roundToInt().coerceIn(0, bitmap.width - 1)
        val bottomY = (shellRectPx.bottom.roundToInt() - 1).coerceIn(0, bitmap.height - 1)
        val bottomPixel = bitmap.getPixel(midX, bottomY)
        assertEquals(
            "Bottom row of Press LoginCardShell must render the 1dp bottom hairline rule",
            ruleStyle.ruleColor.toArgb(),
            bottomPixel,
        )
        assertNotEquals(
            "Bottom hairline rule must be visually distinct from the background",
            surfaceBgArgb,
            bottomPixel,
        )
    }
}
