package app.linkpoint.viewer.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedAccordionSectionRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun lcarsLayoutRendersPillCapAndPreservesTouchTargetAndExpandableSemantics() {
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var expanded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = lcarsLayout,
            ) {
                ThemedAccordionSection(
                    title = "Beacons & Overlays",
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    activeCount = 2,
                    count = 5,
                    activeBadgeTestTag = "accordion_active_badge",
                    countBadgeTestTag = "accordion_count_badge",
                    modifier = Modifier.testTag("accordion_header"),
                ) {
                    Text(
                        text = "Body Content",
                        modifier = Modifier.testTag("accordion_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val pillCapBounds = composeRule.onNodeWithTag(
            "themed_accordion_lcars_pill_cap",
            useUnmergedTree = true,
        ).assertIsDisplayed().getBoundsInRoot()
        assertTrue("Expected LCARS pill cap width > 0", pillCapBounds.width > 0.dp)
        assertTrue("Expected LCARS pill cap height > 0", pillCapBounds.height > 0.dp)

        val header = composeRule.onNodeWithTag("accordion_header")
        header.assertIsDisplayed()
        header.assertHeightIsAtLeast(48.dp)
        header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        composeRule.onNodeWithTag("accordion_active_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("accordion_count_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("accordion_body").assertDoesNotExist()

        header.performClick()
        composeRule.waitForIdle()

        header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        composeRule.onNodeWithTag("accordion_body").assertIsDisplayed()
    }

    @Test
    fun nonLcarsLayoutOmitsLcarsPillCapAndSupportsDangerStyling() {
        val defaultLayout = LayoutPacks.DEFAULT
        var expanded by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = defaultLayout,
            ) {
                ThemedAccordionSection(
                    title = "Danger Zone",
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    isDanger = true,
                    hasActiveOverride = true,
                    activeBadgeTestTag = "danger_active_badge",
                    modifier = Modifier.testTag("danger_accordion_header"),
                ) {
                    Text(
                        text = "Danger Body",
                        modifier = Modifier.testTag("danger_accordion_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(
            "themed_accordion_lcars_pill_cap",
            useUnmergedTree = true,
        ).assertDoesNotExist()
        composeRule.onNodeWithTag("danger_accordion_header")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        composeRule.onNodeWithTag("danger_active_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("danger_accordion_body").assertIsDisplayed()
    }
}
