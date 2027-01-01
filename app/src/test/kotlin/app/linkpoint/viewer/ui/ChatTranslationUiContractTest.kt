package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTranslationUiContractTest {

    private fun loadFiles(vararg files: String): String =
        files.joinToString("\n") { KotlinPackageSourceLookup.readAppSource("app/linkpoint/viewer/ui/$it") }

    @Test
    fun chatMessageActionSheetExposesTranslateAndShowOriginalAction() {
        val source = loadFiles("ChatRichContent.kt", "ChatTranslationComponents.kt")
        assertTrue(source.contains("chat_message_action_translate"))
        assertTrue(source.contains("social_chat_translate_action"))
        assertTrue(source.contains("social_chat_show_original"))
        assertTrue(source.contains("ThemedButton"))
    }

    @Test
    fun chatScreenWiresAutoTranslateChipsInlineFooterAndOutgoingPreview() {
        val source = loadFiles("ChatScreen.kt", "ChatMenusAndVoiceCall.kt", "GroupsChat.kt", "ChatTranslationComponents.kt")
        // Declutter slice 3: local auto-translate lives in the chrome overflow
        // menu (same testTag) instead of a permanent header chip.
        assertTrue(source.contains("OverflowMenuAction"))
        assertTrue(source.contains("local_chat_auto_translate_chip"))
        assertTrue(source.contains("im_auto_translate_chip"))
        assertTrue(source.contains("group_auto_translate_chip"))
        assertTrue(source.contains("InlineTranslationFooter"))
        assertTrue(source.contains("OutgoingTranslationPreviewStrip"))
        assertTrue(source.contains("ModelDownloadConfirmationDialog"))
    }

    @Test
    fun worldChatBarWiresMiniFeedInlineTranslationAndOutgoingPreview() {
        val source = loadFiles("WorldChatBar.kt", "WorldChatBarActions.kt", "WorldChatMiniFeed.kt", "ChatTranslationComponents.kt")
        assertTrue(source.contains("world_chat_translate_toggle"))
        assertTrue(source.contains("world_chat_feed_translated_"))
        assertTrue(source.contains("OutgoingTranslationPreviewStrip"))
        assertTrue(source.contains("rememberOutgoingTranslationPreview"))
    }

    @Test
    fun settingsScreenIncludesOfflineLanguagePackPanel() {
        val settingsScreen = loadFiles("ChatTranslationSettingsSection.kt")
        val settingsPanel = settingsScreen
        assertTrue(settingsScreen.contains("settings_chat_translation_panel"))
        assertTrue(settingsScreen.contains("ChatTranslationSettingsPanel"))
        assertTrue(settingsPanel.contains("OfflineLanguagePacksSheet"))
        assertTrue(settingsPanel.contains("settings_chat_translation_manage_packs"))
        assertTrue(settingsPanel.contains("ThemedSwitchRow"))
    }
}
