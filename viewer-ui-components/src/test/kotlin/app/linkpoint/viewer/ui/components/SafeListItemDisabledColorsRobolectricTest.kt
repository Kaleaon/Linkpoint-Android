package app.linkpoint.viewer.ui.components

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SafeListItemDisabledColorsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun disabledRowUsesOpaqueTokensForHeadlineSupportingAndIconSlots() {
        val enabled = mutableStateOf(true)
        var expectedTitle = Color.Unspecified
        var expectedIcon = Color.Unspecified
        var headline = Color.Unspecified
        var supporting = Color.Unspecified
        var leading = Color.Unspecified
        var trailing = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("aero")) {
                val tokens = rememberThemedControlStateTokens()
                SideEffect {
                    expectedTitle = tokens.listRowDisabledTitleColor
                    expectedIcon = tokens.listRowDisabledIconColor
                }
                SafeListItem(
                    enabled = enabled.value,
                    headlineContent = {
                        val color = LocalContentColor.current
                        SideEffect { headline = color }
                        Text("Headline")
                    },
                    supportingContent = {
                        val color = LocalContentColor.current
                        SideEffect { supporting = color }
                        Text("Supporting")
                    },
                    leadingContent = {
                        val color = LocalContentColor.current
                        SideEffect { leading = color }
                        Text("L")
                    },
                    trailingContent = {
                        val color = LocalContentColor.current
                        SideEffect { trailing = color }
                        Text("T")
                    },
                )
            }
        }
        composeRule.waitForIdle()
        val active = listOf(headline, supporting, leading, trailing)
        composeRule.runOnIdle { enabled.value = false }
        composeRule.waitForIdle()
        assertEquals(expectedTitle, headline)
        assertEquals(expectedIcon, supporting)
        assertEquals(expectedIcon, leading)
        assertEquals(expectedIcon, trailing)
        assertEquals(1f, headline.alpha, 0.0001f)
        assertEquals(1f, supporting.alpha, 0.0001f)
        composeRule.runOnIdle { enabled.value = true }
        composeRule.waitForIdle()
        assertEquals(active, listOf(headline, supporting, leading, trailing))
    }
}
