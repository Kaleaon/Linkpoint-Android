package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.OocBracketStyle
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.PersonaChatRange
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * Behavioral Robolectric Compose UI tests verifying that [PersonaStudioSheet] under the Press
 * layout pack lets two-column persona rows span the wide studio sheet (> 520dp) while centering
 * and capping [PersonaEditorForm] to Press's 520dp reading measure, and keeping single-column
 * clamping and full-width forms on compact phone screens.
 */
@RunWith(RobolectricTestRunner::class)
class RoleplayStudioLayoutComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val pressPack by lazy { LayoutPacks.byKey("press") }

    private fun samplePersonas(): List<RoleplayPersona> = listOf(
        RoleplayPersona(
            id = "persona-alpha",
            displayName = "Captain Mira Vance",
            defaultChatRange = PersonaChatRange.SAY,
            oocBracketStyle = OocBracketStyle.DOUBLE_PAREN,
        ),
        RoleplayPersona(
            id = "persona-beta",
            displayName = "Archivist Corin Hale",
            defaultChatRange = PersonaChatRange.WHISPER,
            oocBracketStyle = OocBracketStyle.DOUBLE_BRACKET,
        ),
    )

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressWideStudioUnclampsTwoColumnRowsAndCentersCappedEditorForm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val personas = samplePersonas()
        personas.forEach(app.host::saveRoleplayPersona)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                    PersonaStudioSheet(
                        host = app.host,
                        onDismiss = {},
                        onOpenIcLogExport = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val sheetBounds = composeRule.onNodeWithTag("persona_studio_sheet", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val rowBounds = composeRule.onNodeWithTag("persona_studio_row_persona-alpha", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val firstCardBounds = composeRule.onNodeWithTag("persona_card_persona-alpha", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val secondCardBounds = composeRule.onNodeWithTag("persona_card_persona-beta", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Expected two-column persona row (${rowBounds.width}) to exceed Press 520.dp measure",
                rowBounds.width > 520.dp,
            )
            assertTrue(
                "Expected persona cards to be laid out side-by-side in two columns " +
                    "(first=$firstCardBounds, second=$secondCardBounds)",
                secondCardBounds.left >= firstCardBounds.right,
            )

            val _ = composeRule.onNodeWithTag("persona_studio_new_button", useUnmergedTree = true)
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            val formBounds = composeRule.onNodeWithTag("persona_editor_form", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val nameFieldBounds = composeRule.onNodeWithTag("persona_editor_name", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Expected PersonaEditorForm (${formBounds.width}) to be capped at Press 520.dp measure",
                formBounds.width <= 520.dp + 1.dp,
            )
            assertTrue(
                "Expected PersonaEditorForm name field (${nameFieldBounds.width}) to stay within Press 520.dp measure",
                nameFieldBounds.width <= 520.dp + 1.dp,
            )

            val sheetCenterX = (sheetBounds.left.value + sheetBounds.right.value) / 2f
            val formCenterX = (formBounds.left.value + formBounds.right.value) / 2f
            assertTrue(
                "Expected PersonaEditorForm (centerX=$formCenterX) to be centered within sheet " +
                    "(centerX=$sheetCenterX, sheet=$sheetBounds, form=$formBounds)",
                abs(formCenterX - sheetCenterX) <= 2f,
            )
        } finally {
            personas.forEach { app.host.deleteRoleplayPersona(it.id) }
        }
    }

    @Test
    fun pressCompactPhoneKeepsSingleColumnListClampedAndFormFullWidth() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val personas = samplePersonas()
        personas.forEach(app.host::saveRoleplayPersona)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                    PersonaStudioSheet(
                        host = app.host,
                        onDismiss = {},
                        onOpenIcLogExport = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val listBounds = composeRule.onNodeWithTag("persona_studio_list", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val firstCardBounds = composeRule.onNodeWithTag("persona_card_persona-alpha", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val secondCardBounds = composeRule.onNodeWithTag("persona_card_persona-beta", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Expected compact phone persona list (${listBounds.width}) to stay within Press 520.dp measure",
                listBounds.width <= 520.dp + 1.dp,
            )
            assertTrue(
                "Expected compact phone persona cards to stack in a single column " +
                    "(first=$firstCardBounds, second=$secondCardBounds)",
                secondCardBounds.top >= firstCardBounds.bottom - 1.dp,
            )

            val _ = composeRule.onNodeWithTag("persona_studio_new_button", useUnmergedTree = true)
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            val formBounds = composeRule.onNodeWithTag("persona_editor_form", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Expected compact phone PersonaEditorForm (${formBounds.width}) to fill compact sheet body width " +
                    "(listWidth=${listBounds.width})",
                abs(formBounds.width.value - listBounds.width.value) <= 2f,
            )
        } finally {
            personas.forEach { app.host.deleteRoleplayPersona(it.id) }
        }
    }
}
