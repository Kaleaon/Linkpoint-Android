package app.linkpoint.viewer.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupChatAndOffersSourceTest {

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("app/$relativePath")
    }

    @Test
    fun chatScreenIncludesGroupsTabLazySessionJoinAndSessionNoticeList() {
        val chatSource = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/ChatScreen.kt").readText()
        assertTrue(chatSource.contains("chat_tab_local"))
        assertTrue(chatSource.contains("chat_tab_messages"))
        assertTrue(chatSource.contains("chat_tab_groups"))
        assertTrue(chatSource.contains("host.session.startGroupSession("))
        assertTrue(chatSource.contains("host.session.sendGroupChat("))
        assertTrue(chatSource.contains("group_session_notice_list"))
        assertFalse(chatSource.contains("CircularProgressIndicator"))
    }

    @Test
    fun offersBannerAndGroupsScreenExposeEnrollmentFeeAttachmentsAndIcsExport() {
        val infoSource = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/InfoScreens.kt").readText()
        assertTrue(infoSource.contains("pending_offers_banner"))
        assertTrue(infoSource.contains("group_invite_fee_badge"))
        assertTrue(infoSource.contains("Enrollment fee: L$"))
        assertTrue(infoSource.contains("offer_accept_button"))
        assertTrue(infoSource.contains("offer_decline_button"))
        assertTrue(infoSource.contains("notice_accept_attachment_"))
        assertTrue(infoSource.contains("notice_decline_attachment_"))
        assertTrue(infoSource.contains("notice_export_ics_"))
        assertTrue(infoSource.contains("Ics.fromGroupNotice("))
        assertFalse(infoSource.contains("CircularProgressIndicator"))
    }
}
