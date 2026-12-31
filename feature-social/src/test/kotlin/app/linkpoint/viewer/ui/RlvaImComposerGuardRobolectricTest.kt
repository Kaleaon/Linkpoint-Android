package app.linkpoint.viewer.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ViewerHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class RlvaImComposerGuardRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun composerGuardPreservesDraftsAndSurfacesErrorWhenRestricted() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val collarId = UUID.randomUUID()
            val blockedPeer = UUID.randomUUID()
            val exemptPeer = UUID.randomUUID()
            val groupId = UUID.randomUUID()
            val confId = UUID.randomUUID()

            host.setRlvaEnabled(true)
            val _ = host.session.rlva.processCommand(collarId, "Collar", "@sendim=n,sendim:$exemptPeer=add")

            val rlvaError = app.getString(UiComponentsR.string.core_notice_rlva_im_restricted)

            // 1. Private IM composer guard blocks, sets inline error, and keeps draft intact.
            val imKey = ChatDraftKey.Im(blockedPeer)
            host.chatDrafts.setDraft(imKey, "Draft IM text")
            var capturedImError: String? = null
            val imSent = dispatchPrivateImWithRlvaGuard(
                host = host,
                peerId = blockedPeer,
                peerName = "Blocked Resident",
                outgoingText = "Draft IM text",
                payload = "Draft IM text",
                draftKey = imKey,
                disconnectedMsg = "Disconnected",
                queueFullMsg = "Queue full",
                rlvaImRestrictedMsg = rlvaError,
                onError = { capturedImError = it },
            )
            assertFalse(imSent)
            assertEquals(rlvaError, capturedImError)
            assertEquals("Draft IM text", host.chatDrafts.draftFlow(imKey).value)

            // 2. Group chat composer guard blocks, sets inline error, and keeps draft intact.
            val groupKey = ChatDraftKey.Group(groupId)
            host.chatDrafts.setDraft(groupKey, "Draft group text")
            var capturedGroupError: String? = null
            val groupSent = dispatchGroupChatWithRlvaGuard(
                host = host,
                groupId = groupId,
                groupName = "Builders",
                outgoingText = "Draft group text",
                payload = "Draft group text",
                draftKey = groupKey,
                disconnectedMsg = "Disconnected",
                queueFullMsg = "Queue full",
                rlvaImRestrictedMsg = rlvaError,
                onError = { capturedGroupError = it },
            )
            assertFalse(groupSent)
            assertEquals(rlvaError, capturedGroupError)
            assertEquals("Draft group text", host.chatDrafts.draftFlow(groupKey).value)

            // 3. Conference composer guard blocks, sets inline error, and keeps draft intact.
            val confKey = ChatDraftKey.Conference(confId)
            host.chatDrafts.setDraft(confKey, "Draft conference text")
            var capturedConfError: String? = null
            val confSent = dispatchConferenceChatWithRlvaGuard(
                host = host,
                conferenceSessionId = confId,
                outgoingText = "Draft conference text",
                draftKey = confKey,
                rlvaImRestrictedMsg = rlvaError,
                onError = { capturedConfError = it },
            )
            assertFalse(confSent)
            assertEquals(rlvaError, capturedConfError)
            assertEquals("Draft conference text", host.chatDrafts.draftFlow(confKey).value)

            // 4. Exempted UUID and Linden Lab staff are not blocked by isRlvaImSendBlocked.
            assertFalse(isRlvaImSendBlocked(host, exemptPeer, "Exempt Resident"))
            assertFalse(isRlvaImSendBlocked(host, blockedPeer, "Governor Linden"))
            assertTrue(isRlvaImSendBlocked(host, blockedPeer, "Blocked Resident"))

            // 5. Parameterized @sendim:<uuid>=n exempts the resident under @sendim=n and clears with =rem.
            host.session.rlva.clearAll()
            val _ = host.session.rlva.processCommand(collarId, "Collar", "@sendim=n,sendim:$exemptPeer=n")
            assertTrue(isRlvaImSendBlocked(host, blockedPeer, "Blocked Resident"))
            assertFalse(isRlvaImSendBlocked(host, exemptPeer, "Exempt Resident"))
            val _ = host.session.rlva.processCommand(collarId, "Collar", "@sendim:$exemptPeer=rem")
            assertTrue(isRlvaImSendBlocked(host, exemptPeer, "Exempt Resident"))
        } finally {
            host.close()
        }
    }
}
