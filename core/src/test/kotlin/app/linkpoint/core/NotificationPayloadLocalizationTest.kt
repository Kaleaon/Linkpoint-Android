package app.linkpoint.core

import app.linkpoint.core.model.ExperiencePermissionPrompt
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InMemoryNotificationStore
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationCodec
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.NotificationPayload
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationResolutionReason
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.PersistedNotifications
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.voice.IncomingVoiceCall
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class NotificationPayloadLocalizationTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `NotificationCodec round-trips all NotificationPayload and NotificationResolutionReason variants`() {
        val payloads: List<NotificationPayload> = listOf(
            NotificationPayload.SimulatorAlert(
                senderIsObject = true,
                senderName = "Greeter Bot",
                message = "Welcome to Sandhaven!",
            ),
            NotificationPayload.RegionRestart(
                regionName = "Sandhaven",
                countdownText = "2m 00s",
                senderName = "System",
                serverMessage = "Region restarting in 2 minutes.",
            ),
            NotificationPayload.WebLink(
                objectName = "Info Kiosk",
                message = "Visit our docs",
            ),
            NotificationPayload.ScriptPermission(
                objectName = "Vendor Box",
                ownerName = "Alice Resident",
                questions = ScriptPermissionPrompt.PERM_DEBIT or ScriptPermissionPrompt.PERM_TRIGGER_ANIMATION,
                isDebitRequest = true,
                requiresCaution = true,
                permissionLabels = listOf("Take Linden Dollars (L$) from you", "Animate your avatar"),
            ),
            NotificationPayload.ExperiencePermission(
                title = "Quest Grid",
                ownerName = "Bob Builder",
                objectName = "Portal Gate",
                description = "Allows teleporting between quest zones.",
            ),
            NotificationPayload.ScriptDialog(
                objectName = "Chair",
                ownerName = "Carol Maker",
                message = "Choose a pose:",
            ),
            NotificationPayload.LureOffer(
                fromName = "Dana Friend",
                message = "Come see the gallery!",
            ),
            NotificationPayload.TeleportRequestOffer(
                fromName = "Evan Explorer",
                message = "May I join you?",
            ),
            NotificationPayload.FriendOffer(
                fromName = "Fiona Neighbor",
                message = "Let's stay in touch",
            ),
            NotificationPayload.CallingCardOffer(
                fromName = "George Guide",
                message = "Here is my card",
            ),
            NotificationPayload.InventoryOffer(
                fromName = "Hannah Shop",
                itemName = "Starter Outfit",
                assetType = 7,
                isTaskOffer = true,
            ),
            NotificationPayload.GroupInvitationOffer(
                groupName = "Builders Guild",
                inviterName = "Ivan Lead",
                membershipFee = 50,
            ),
            NotificationPayload.ConferenceInvitationOffer(
                sessionName = "Town Hall",
                inviterName = "Julia Host",
                message = "Meeting starting now",
            ),
            NotificationPayload.MissedVoiceCall(
                isGroupCall = true,
                sessionName = "Builders Guild",
                callerName = "Bob Builder",
            ),
            NotificationPayload.GroupNotice(
                subject = "Weekly Build Night",
                groupName = "Builders Guild",
                senderName = "Ivan Lead",
                body = "Bring your mesh prototypes.",
            ),
        )

        val reasons: List<NotificationResolutionReason> = listOf(
            NotificationResolutionReason.Dismissed,
            NotificationResolutionReason.Opened,
            NotificationResolutionReason.RestartCancelled,
            NotificationResolutionReason.RestartSuperseded,
            NotificationResolutionReason.LeftRestartingRegion,
            NotificationResolutionReason.SessionDisconnected,
            NotificationResolutionReason.ExpiredPreviousSession,
            NotificationResolutionReason.ExpiredLoggedOut,
            NotificationResolutionReason.ExpiredLeftRegion,
            NotificationResolutionReason.ExpiredSupersededDialog,
            NotificationResolutionReason.DialogSelected("Sit"),
            NotificationResolutionReason.DialogReplied,
            NotificationResolutionReason.Granted,
            NotificationResolutionReason.Denied,
            NotificationResolutionReason.Ignored,
            NotificationResolutionReason.Allowed,
            NotificationResolutionReason.Blocked,
            NotificationResolutionReason.Forgot,
            NotificationResolutionReason.Accepted,
            NotificationResolutionReason.Declined,
            NotificationResolutionReason.Joined,
            NotificationResolutionReason.SavedToInventory,
            NotificationResolutionReason.Closed,
        )

        val records = List(maxOf(payloads.size, reasons.size)) { index ->
            NotificationRecord(
                id = "notif-$index",
                category = NotificationCategory.ACTIONABLE,
                kind = NotificationKind.OFFER,
                title = "Fallback Title $index",
                subtitle = "Fallback Subtitle $index",
                body = "Fallback Body $index",
                timestampMs = 1_700_000_000_000L + index,
                status = NotificationStatus.RESOLVED,
                resolutionSummary = "Fallback Resolution $index",
                payload = payloads[index % payloads.size],
                resolutionReason = reasons[index % reasons.size],
            )
        }

        val encoded = NotificationCodec.encode(PersistedNotifications(items = records))
        val decoded = NotificationCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(records.size, decoded!!.items.size)
        for (i in records.indices) {
            assertEquals("Payload mismatch at index $i", records[i].payload, decoded.items[i].payload)
            assertEquals("ResolutionReason mismatch at index $i", records[i].resolutionReason, decoded.items[i].resolutionReason)
        }
    }

    @Test
    fun `NotificationCodec decodes legacy snapshot without payload or resolutionReason`() {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "items": [
                {
                  "id": "legacy-1",
                  "category": "ALERTS",
                  "kind": "SIMULATOR_ALERT",
                  "title": "Simulator Alert",
                  "subtitle": "System",
                  "body": "Legacy server message",
                  "timestampMs": 1700000000000,
                  "status": "DISMISSED",
                  "resolutionSummary": "Dismissed"
                }
              ]
            }
        """.trimIndent()

        val decoded = NotificationCodec.decode(legacyJson)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.items.size)
        val item = decoded.items.single()
        assertEquals("legacy-1", item.id)
        assertEquals("Simulator Alert", item.title)
        assertEquals("System", item.subtitle)
        assertEquals("Legacy server message", item.body)
        assertEquals("Dismissed", item.resolutionSummary)
        assertNull(item.payload)
        assertNull(item.resolutionReason)
    }

    @Test
    fun `ViewerSession producers and resolution paths populate typed payload and resolutionReason`() {
        val store = InMemoryNotificationStore()
        val sc = liveIoTestScope()
        try {
            val session = createTestViewerSession(
                http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
                scope = sc,
                notificationStore = store,
                logoutTimeoutMs = DEFAULT_TEST_LOGOUT_TIMEOUT_MS,
            )

            session.onAlertMessage(
                message = "Scheduled maintenance soon.",
                modal = false,
                senderName = "Estate Manager",
                senderIsObject = false,
            )
            val alertRecord = session.notifications.value.first { it.kind == NotificationKind.SIMULATOR_ALERT }
            assertEquals(
                NotificationPayload.SimulatorAlert(
                    senderIsObject = false,
                    senderName = "Estate Manager",
                    message = "Scheduled maintenance soon.",
                ),
                alertRecord.payload,
            )
            assertEquals("Simulator Alert", alertRecord.title)

            val permPrompt = ScriptPermissionPrompt(
                taskId = UUID.randomUUID(),
                itemId = UUID.randomUUID(),
                objectName = "Tip Jar",
                objectOwner = "Alice Resident",
                questions = ScriptPermissionPrompt.PERM_DEBIT,
            )
            session.recordScriptPermissionNotification(permPrompt)
            val permRecord = session.notifications.value.first { it.kind == NotificationKind.SCRIPT_PERMISSION }
            val permPayload = permRecord.payload as? NotificationPayload.ScriptPermission
            assertNotNull(permPayload)
            assertEquals("Tip Jar", permPayload!!.objectName)
            assertEquals("Alice Resident", permPayload.ownerName)
            assertTrue(permPayload.isDebitRequest)
            assertTrue(permPayload.requiresCaution)

            val dialogPrompt = ScriptDialog(
                objectId = UUID.randomUUID(),
                objectName = "Teleporter",
                ownerName = "Bob Builder",
                message = "Select a floor",
                channel = 42,
                imageId = UUID.randomUUID(),
                buttons = listOf("Lobby", "Roof"),
            )
            session.recordScriptDialogNotification(dialogPrompt)
            val dialogRecord = session.notifications.value.first { it.kind == NotificationKind.SCRIPT_DIALOG }
            assertEquals(
                NotificationPayload.ScriptDialog(
                    objectName = "Teleporter",
                    ownerName = "Bob Builder",
                    message = "Select a floor",
                ),
                dialogRecord.payload,
            )

            val expPrompt = ExperiencePermissionPrompt(
                experienceId = UUID.randomUUID(),
                experienceName = "Sky Race",
                ownerName = "Carol Racer",
                objectName = "Start Gate",
                description = "Track lap times",
            )
            session.recordExperiencePermissionNotification(expPrompt)
            val expRecord = session.notifications.value.first { it.kind == NotificationKind.EXPERIENCE_PERMISSION }
            assertEquals(
                NotificationPayload.ExperiencePermission(
                    title = "Sky Race",
                    ownerName = "Carol Racer",
                    objectName = "Start Gate",
                    description = "Track lap times",
                ),
                expRecord.payload,
            )

            val lureOffer = PendingOffer.Lure(
                id = UUID.randomUUID(),
                fromName = "Dana Friend",
                text = "Join me at the beach!",
                fromAgentId = UUID.randomUUID(),
            )
            session.recordOfferNotification(lureOffer)
            val lureRecord = session.notifications.value.first { it.kind == NotificationKind.OFFER }
            assertEquals(NotificationOfferSubtype.LURE, lureRecord.offerSubtype)
            assertEquals(
                NotificationPayload.LureOffer(
                    fromName = "Dana Friend",
                    message = "Join me at the beach!",
                ),
                lureRecord.payload,
            )

            val groupNotice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = UUID.randomUUID(),
                groupName = "Builders Guild",
                senderName = "Ivan Lead",
                subject = "Showcase Tonight",
                body = "Starts at 6 PM SLT",
                timestampMs = 1_700_000_000_000L,
            )
            session.recordGroupNoticeNotification(groupNotice)
            val noticeRecord = session.notifications.value.first { it.kind == NotificationKind.GROUP_NOTICE }
            assertEquals(
                NotificationPayload.GroupNotice(
                    subject = "Showcase Tonight",
                    groupName = "Builders Guild",
                    senderName = "Ivan Lead",
                    body = "Starts at 6 PM SLT",
                ),
                noticeRecord.payload,
            )

            val missedCall = IncomingVoiceCall(
                callId = "voice-call-1",
                sessionId = UUID.randomUUID(),
                callerId = UUID.randomUUID(),
                callerName = "Alice Resident",
                sessionName = "Alice Resident",
                isGroupCall = false,
                receivedAtMs = 1_700_000_000_000L,
            )
            val voiceRecord = session.recordMissedVoiceCall(missedCall)
            assertEquals(
                NotificationPayload.MissedVoiceCall(
                    isGroupCall = false,
                    sessionName = "Alice Resident",
                    callerName = "Alice Resident",
                ),
                voiceRecord.payload,
            )

            session.onLoadUrl(
                objectName = "Guide Sign",
                objectId = UUID.randomUUID(),
                ownerId = UUID.randomUUID(),
                ownerIsGroup = false,
                message = "Read the welcome guide",
                url = "https://example.com/guide",
            )
            val linkRecord = session.notifications.value.first { it.kind == NotificationKind.WEB_LINK }
            assertEquals(
                NotificationPayload.WebLink(
                    objectName = "Guide Sign",
                    message = "Read the welcome guide",
                ),
                linkRecord.payload,
            )

            session.markWebLinkOpened(linkRecord.id)
            val openedLink = session.notifications.value.first { it.id == linkRecord.id }
            assertEquals(NotificationResolutionReason.Opened, openedLink.resolutionReason)
            assertEquals("Opened", openedLink.resolutionSummary)

            session.dismissNotification(alertRecord.id)
            val dismissedAlert = session.notifications.value.first { it.id == alertRecord.id }
            assertEquals(NotificationResolutionReason.Dismissed, dismissedAlert.resolutionReason)
            assertEquals("Dismissed", dismissedAlert.resolutionSummary)
        } finally {
            sc.cancel()
        }
    }
}
