package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
class OfflineLanguagePacksAccessibilityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun offlineLanguagePackButtonsExposeEntityQualifiedSemanticsWithoutDuplicateText() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val activeLocale = ctx.resources.configuration.locales.get(0) ?: Locale.getDefault()
        val spanishName = SupportedTranslationLanguages.all.first { it.code == "es" }.localizedDisplayName(activeLocale)
        val japaneseName = SupportedTranslationLanguages.all.first { it.code == "ja" }.localizedDisplayName(activeLocale)
        val deleteLabel = ctx.getString(FeatureSettingsR.string.settings_chat_translation_pack_delete)
        val downloadLabel = ctx.getString(FeatureSettingsR.string.settings_chat_translation_pack_download)

        var deletedCode: String? = null
        var downloadedCode: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                OfflineLanguagePacksSheet(
                    downloadedModels = setOf("es"),
                    packStates = emptyMap(),
                    onDownload = { downloadedCode = it },
                    onDelete = { deletedCode = it },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Filter to Spanish (downloaded -> Delete button).
        composeRule.onNodeWithTag("offline_packs_search_input").performTextInput("es")
        composeRule.waitForIdle()

        val deleteNode = composeRule.onNodeWithTag("offline_pack_delete_es")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val expectedDeleteCd = AccessibleControlsDefaults.formatEntityActionLabel(deleteLabel, spanishName)
        assertEquals(listOf(expectedDeleteCd), deleteNode.config.getOrNull(SemanticsProperties.ContentDescription))
        assertTrue(expectedDeleteCd.startsWith(deleteLabel))
        assertEquals(Role.Button, deleteNode.config.getOrNull(SemanticsProperties.Role))
        assertTrue(
            "Delete button should not duplicate child text in semantics",
            deleteNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty(),
        )
        val _ = composeRule.onNodeWithTag("offline_pack_delete_es").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_pack_delete_confirm")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals("es", deletedCode)

        // Filter to Japanese (not downloaded -> Download button).
        composeRule.onNodeWithTag("offline_packs_search_input").performTextClearance()
        composeRule.onNodeWithTag("offline_packs_search_input").performTextInput("ja")
        composeRule.waitForIdle()

        val downloadNode = composeRule.onNodeWithTag("offline_pack_download_ja")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val expectedDownloadCd = AccessibleControlsDefaults.formatEntityActionLabel(downloadLabel, japaneseName)
        assertEquals(listOf(expectedDownloadCd), downloadNode.config.getOrNull(SemanticsProperties.ContentDescription))
        assertTrue(expectedDownloadCd.startsWith(downloadLabel))
        assertEquals(Role.Button, downloadNode.config.getOrNull(SemanticsProperties.Role))
        assertTrue(
            "Download button should not duplicate child text in semantics",
            downloadNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty(),
        )
        val _ = composeRule.onNodeWithTag("offline_pack_download_ja").performClick()
        assertEquals("ja", downloadedCode)
    }
}
