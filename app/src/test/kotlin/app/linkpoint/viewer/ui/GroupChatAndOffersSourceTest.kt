package app.linkpoint.viewer.ui

import androidx.compose.material.icons.Icons
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.theme.icons.filled.FlightTakeoff
import app.linkpoint.viewer.theme.icons.filled.Groups
import app.linkpoint.viewer.theme.icons.filled.Inventory2
import app.linkpoint.viewer.theme.icons.filled.PersonAdd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class GroupChatAndOffersSourceTest {

    @Test
    fun chatScreenIncludesGroupsTabLazySessionJoinAndSessionNoticeList() {
        val rootSource = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        val chatSource = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(rootSource.contains("chat_tab_local"))
        assertTrue(rootSource.contains("chat_tab_messages"))
        assertTrue(rootSource.contains("chat_tab_groups"))
        assertTrue(chatSource.contains("host.session.startGroupSession("))
        assertTrue(chatSource.contains("host.session.sendGroupChat("))
        assertTrue(chatSource.contains("group_session_notice_list"))
        assertFalse(Regex("""\bCircularProgressIndicator\b""").containsMatchIn(chatSource))
    }

    @Test
    fun offersBannerAndGroupsScreenExposeEnrollmentFeeAttachmentsAndIcsExport() {
        val systemDialogHostSource = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        val infoSource = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui") + KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(systemDialogHostSource.contains("pending_offers_banner"))
        assertTrue(systemDialogHostSource.contains("group_invite_fee_badge"))
        assertTrue(systemDialogHostSource.contains("R.string.system_dialog_group_enrollment_fee_paid"))
        assertTrue(systemDialogHostSource.contains("offer_accept_button"))
        assertTrue(systemDialogHostSource.contains("offer_decline_button"))
        assertTrue(Regex("^(?=[\\s\\S]*notice_accept_attachment_)(?=[\\s\\S]*notice_decline_attachment_)").containsMatchIn(infoSource))
        assertTrue(infoSource.contains("notice_export_ics_"))
        assertTrue(infoSource.contains("Ics.fromGroupNotice("))
        assertFalse(Regex("""\bCircularProgressIndicator\b""").containsMatchIn(infoSource))
    }

    @Test
    fun resolvedOfferNotificationIconsUsePersistedSubtypeWhenLiveOfferIsNull() {
        assertEquals(Icons.Filled.PersonAdd, offerNotificationIcon(null, NotificationOfferSubtype.FRIEND))
        assertEquals(Icons.Filled.Inventory2, offerNotificationIcon(null, NotificationOfferSubtype.INVENTORY))
        assertEquals(Icons.Filled.Groups, offerNotificationIcon(null, NotificationOfferSubtype.GROUP_INVITATION))
        assertEquals(Icons.Filled.FlightTakeoff, offerNotificationIcon(null, NotificationOfferSubtype.LURE))
        assertEquals(Icons.Filled.FlightTakeoff, offerNotificationIcon(null, NotificationOfferSubtype.TELEPORT_REQUEST))
        assertEquals(Icons.Filled.FlightTakeoff, offerNotificationIcon(null, null))
    }

    @Test
    fun taskOfferBlockUsesGroupOrAgentMuteTypeMatchingOwnerKind() {
        val residentTaskOffer = PendingOffer.InventoryOffer(
            id = UUID.randomUUID(),
            fromName = "Vendor Prim",
            text = "Shirt",
            fromId = UUID.randomUUID(),
            assetType = 5,
            isTaskOffer = true,
            fromGroup = false,
        )
        val groupTaskOffer = PendingOffer.InventoryOffer(
            id = UUID.randomUUID(),
            fromName = "Group Vendor Prim",
            text = "Landmark",
            fromId = UUID.randomUUID(),
            assetType = 3,
            isTaskOffer = true,
            fromGroup = true,
        )
        val avatarOffer = PendingOffer.InventoryOffer(
            id = UUID.randomUUID(),
            fromName = "Friend Resident",
            text = "Gift",
            fromId = UUID.randomUUID(),
            assetType = 6,
            isTaskOffer = false,
            fromGroup = false,
        )
        assertEquals(MuteType.AGENT, offerBlockMuteType(residentTaskOffer))
        assertEquals(MuteType.GROUP, offerBlockMuteType(groupTaskOffer))
        assertEquals(MuteType.AGENT, offerBlockMuteType(avatarOffer))
    }

    @Test
    fun notificationCenterRendersGroupNoticeAndGroupsScreenRemovesDuplicatePlainTextSection() {
        val notifSource = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(notifSource.contains("NotificationKind.GROUP_NOTICE -> LinkpointIcons.Comms.GroupNotice"))
        assertTrue(notifSource.contains("LinkifiedMessageText("))
        assertTrue(notifSource.contains("host.session.acceptGroupNoticeAttachment(groupNotice)"))
        assertTrue(notifSource.contains("host.session.declineGroupNoticeAttachment(groupNotice)"))
        assertTrue(notifSource.contains("host.openNotificationDrawer()"))

        val infoSource = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui", symbolName = "GroupDetailView")
        assertFalse(infoSource.contains("Opened & Live Notices"))
        assertFalse(infoSource.contains("receivedGroupNotices"))
    }
}
