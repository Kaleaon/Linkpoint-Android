package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.GroupNotificationDeliveryMode
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Behavioral Compose Robolectric tests verifying Skeuomorph tactile bevel behavior
 * on [GroupNotificationRulesSheetContent]:
 * - Selected delivery mode cards invert bevel (`raised = false`) and unselected cards
 *   depress bevel while pressed through the shared [ThemedRadioRow] `interactionSource`.
 * - Removable keyword chips render via `ThemedRemovableTagChip` and remove keywords on tap.
 */
@RunWith(RobolectricTestRunner::class)
class GroupNotificationRulesTactileComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSocialR.string.group_notif_rules_delivery_mode_heading
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private fun enclosingBevelForTag(tag: String): RoundedTactileBevelElement {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val _ = node.assertExists()
        var current: LayoutInfo? = node.fetchSemanticsNode().layoutInfo
        while (current != null) {
            val bevel = current.getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .firstOrNull()
            if (bevel != null) return bevel
            current = current.parentInfo
        }
        error("No enclosing RoundedTactileBevelElement found for tag '$tag'")
    }

    @Test
    fun deliveryModeCardsInvertBevelWhenSelectedAndDepressOnPress() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                Box(modifier = Modifier.width(360.dp)) {
                    GroupNotificationRulesSheetContent(
                        groupName = "Builders Collective",
                        initialRule = GroupNotificationRule(
                            deliveryMode = GroupNotificationDeliveryMode.ALL,
                            negativeKeywords = "spam, promo",
                        ),
                        activeSilenceRule = null,
                        onSaveRule = {},
                        onQuickSnooze = {},
                        onUnmute = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertFalse("Selected delivery mode card must start sunken", enclosingBevelForTag("group_notif_mode_all").raised)
        assertTrue("Unselected delivery mode card must start raised", enclosingBevelForTag("group_notif_mode_mentions").raised)

        val mentionsNode = composeRule.onNodeWithTag("group_notif_mode_mentions")
        val _ = mentionsNode.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(150L)
        composeRule.waitForIdle()
        assertFalse("Unselected delivery mode card must depress bevel while pressed", enclosingBevelForTag("group_notif_mode_mentions").raised)

        val _ = mentionsNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertFalse("Newly selected delivery mode card must stay sunken", enclosingBevelForTag("group_notif_mode_mentions").raised)
        assertTrue("Previously selected delivery mode card must restore raised bevel", enclosingBevelForTag("group_notif_mode_all").raised)

        // Expand spam keywords accordion and verify ThemedRemovableTagChip removal works.
        val _ = composeRule.onNodeWithTag("group_notif_spam_keywords_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        val spamChip = composeRule.onNodeWithTag("group_notif_spam_chip_spam")
        val _ = spamChip.performScrollTo().assertIsDisplayed()
        val _ = spamChip.performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Clicking removable spam keyword chip must remove it",
            0,
            composeRule.onAllNodesWithTag("group_notif_spam_chip_spam").fetchSemanticsNodes().size,
        )
    }
}
