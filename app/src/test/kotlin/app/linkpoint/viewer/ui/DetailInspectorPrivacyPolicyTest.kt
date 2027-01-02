package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.NotificationPrivacyPolicy
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.RlvaPrivacyPolicy
import app.linkpoint.viewer.RlvaPrivacyRedactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class DetailInspectorPrivacyPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val selfId = UUID.fromString("10000000-0000-4000-8000-000000000001")
    private val allowedId = UUID.fromString("10000000-0000-4000-8000-000000000002")
    private val blockedId = UUID.fromString("10000000-0000-4000-8000-000000000003")
    private val lockObjectId = UUID.fromString("20000000-0000-4000-8000-000000000001")

    @Test
    fun unrestrictedPolicyPreservesLocationNamesDistancesAndProfileAccess() {
        val policy = DetailInspectorPrivacyPolicy(selfId = selfId)

        assertFalse(policy.hideLocation)
        assertFalse(policy.hideNamesGlobally)
        assertFalse(policy.hideNearby)
        assertTrue(policy.canShowNameFor(allowedId))
        assertTrue(policy.canShowNameFor(blockedId))
        assertTrue(policy.canOpenProfile(blockedId))
        assertEquals("Caledon Oxbridge", policy.redactRegionName("Caledon Oxbridge"))
        assertEquals("Main Plaza", policy.redactParcelName("Main Plaza"))
        assertEquals("Welcome to the plaza", policy.redactParcelDescription("Welcome to the plaza"))
        assertEquals(
            "https://stream.example/live.mp3",
            policy.redactParcelMusicUrl(
                rawMusicUrl = "https://stream.example/live.mp3",
                obscureMusic = false,
                hiddenLabel = "Location Hidden",
                noStreamLabel = "No audio stream",
            ),
        )
        assertEquals("128, 64, 25", policy.redactCoordinates(128.4f, 64.9f, 25.1f))
        assertEquals(
            "12.5 m",
            policy.redactDistanceMeters(12.5f) { value -> "$value m" },
        )
        assertEquals("Alice Resident", policy.redactResidentName("Alice Resident", avatarId = blockedId))
        assertEquals("Alice's Conference", policy.redactConferenceTitle("Alice's Conference"))
        assertEquals(
            "Alice Resident | +L$100 | Gift",
            policy.redactTransactionReceiptSummary(
                counterpartyName = "Alice Resident",
                signedAmount = "+L$100",
                detailsText = "Gift",
                targetId = blockedId,
                isResident = true,
            ),
        )
        assertTrue(policy.canShowMuteUuid(MuteType.AGENT, blockedId))
        assertTrue(policy.canShowMuteUuid(MuteType.OBJECT, lockObjectId))
    }

    @Test
    fun privacyShieldRedactsLocationNamesAndOverridesRlvaPerAvatarExceptions() {
        val rlva = RlvaEngine().apply {
            enabled = true
            val _ = processCommand(lockObjectId, "Collar", "@shownames=n,shownames:$allowedId=add")
        }
        val rlvaPolicy = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = rlva)
        val policy = DetailInspectorPrivacyPolicy(
            displayPrivacyPolicy = NotificationPrivacyPolicy(hideNames = true, hideLocation = true),
            rlvaPolicy = rlvaPolicy,
            privacyShieldActive = true,
            canShowNearby = true,
            selfId = selfId,
        )

        assertTrue(policy.hideLocation)
        assertTrue(policy.hideNamesGlobally)
        assertTrue(policy.canShowNameFor(selfId))
        assertFalse(policy.canShowNameFor(allowedId))
        assertFalse(policy.canShowNameFor(blockedId))
        assertFalse(policy.canOpenProfile(allowedId))
        assertFalse(policy.canOpenProfile(blockedId))
        assertEquals("Location Hidden", policy.redactRegionName("Caledon Oxbridge"))
        assertEquals("Location Hidden", policy.redactParcelName("Main Plaza"))
        assertEquals("", policy.redactParcelDescription("Secret hideout"))
        assertEquals(
            "Location Hidden",
            policy.redactParcelMusicUrl(
                rawMusicUrl = "https://stream.example/live.mp3",
                obscureMusic = false,
                hiddenLabel = "Location Hidden",
                noStreamLabel = "No audio stream",
            ),
        )
        assertEquals(
            "No audio stream",
            policy.redactParcelMusicUrl(
                rawMusicUrl = "",
                obscureMusic = false,
                hiddenLabel = "Location Hidden",
                noStreamLabel = "No audio stream",
            ),
        )
        assertEquals("Location Hidden", policy.redactCoordinates(128f, 64f, 25f))
        assertEquals("—", policy.redactDistanceMeters(12.5f) { value -> "$value m" })
        assertEquals("My Self", policy.redactResidentName("My Self", avatarId = selfId))
        assertEquals(
            PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
            policy.redactResidentName("Allowed Friend", avatarId = allowedId),
        )
        assertEquals(
            PrivacyShieldPolicy.DEFAULT_REDACTED_CONFERENCE_TITLE,
            policy.redactConferenceTitle("Alice's Conference"),
        )
        assertEquals(
            "Resident | -L$50 | Tip",
            policy.redactTransactionReceiptSummary(
                counterpartyName = "Allowed Friend",
                signedAmount = "-L$50",
                detailsText = "Tip",
                targetId = allowedId,
                isResident = true,
            ),
        )
        assertFalse(policy.canShowMuteUuid(MuteType.AGENT, allowedId))
        assertFalse(policy.canShowMuteUuid(MuteType.BY_NAME, allowedId))
        assertTrue(policy.canShowMuteUuid(MuteType.OBJECT, lockObjectId))
        assertFalse(policy.canShowMuteUuid(MuteType.OBJECT, MuteListCodec.NULL_UUID))
    }

    @Test
    fun rlvaShowLocOnlyRedactsLocationFieldsWhileKeepingResidentNames() {
        val rlva = RlvaEngine().apply {
            enabled = true
            val _ = processCommand(lockObjectId, "Collar", "@showloc=n")
        }
        val rlvaPolicy = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = rlva)
        val policy = DetailInspectorPrivacyPolicy(
            displayPrivacyPolicy = NotificationPrivacyPolicy(hideNames = false, hideLocation = true),
            rlvaPolicy = rlvaPolicy,
            privacyShieldActive = false,
            canShowNearby = true,
            selfId = selfId,
        )

        assertTrue(policy.hideLocation)
        assertFalse(policy.hideNamesGlobally)
        assertEquals("Location Hidden", policy.redactRegionName("Ahern"))
        assertEquals("Location Hidden", policy.redactParcelName("Sandbox"))
        assertEquals("", policy.redactParcelDescription("Public sandbox"))
        assertEquals("Location Hidden", policy.redactCoordinates(10f, 20f, 30f))
        assertEquals("—", policy.redactDistanceMeters(4.0f) { "$it m" })
        assertEquals("Alice Resident", policy.redactResidentName("Alice Resident", avatarId = blockedId))
        assertTrue(policy.canOpenProfile(blockedId))
    }

    @Test
    fun rlvaShowNamesPreservesPerAvatarExceptionSelfAndScriptedObjects() {
        val rlva = RlvaEngine().apply {
            enabled = true
            val _ = processCommand(lockObjectId, "Collar", "@shownames=n,shownames:$allowedId=add")
        }
        val rlvaPolicy = RlvaPrivacyRedactor.resolve(rlvaEnabled = true, rlva = rlva)
        val policy = DetailInspectorPrivacyPolicy(
            displayPrivacyPolicy = NotificationPrivacyPolicy(hideNames = true, hideLocation = false),
            rlvaPolicy = rlvaPolicy,
            privacyShieldActive = false,
            canShowNearby = true,
            selfId = selfId,
        )

        assertFalse(policy.hideLocation)
        assertTrue(policy.hideNamesGlobally)
        assertTrue(policy.canShowNameFor(selfId))
        assertTrue(policy.canShowNameFor(allowedId))
        assertFalse(policy.canShowNameFor(blockedId))
        assertTrue(policy.canOpenProfile(allowedId))
        assertFalse(policy.canOpenProfile(blockedId))
        assertTrue(policy.canShowMuteUuid(MuteType.AGENT, allowedId))
        assertFalse(policy.canShowMuteUuid(MuteType.AGENT, blockedId))

        assertEquals("Allowed Friend", policy.redactResidentName("Allowed Friend", avatarId = allowedId))
        assertEquals("Resident", policy.redactResidentName("Hidden Resident", avatarId = blockedId))
        assertEquals("My Avatar", policy.redactResidentName("My Avatar", avatarId = selfId))

        val allowedEntry = ChatEntry(
            id = 1L,
            kind = ChatKind.LOCAL,
            fromId = allowedId,
            fromName = "Allowed Friend",
            text = "hi",
            timestampMs = 1L,
        )
        val blockedEntry = ChatEntry(
            id = 2L,
            kind = ChatKind.LOCAL,
            fromId = blockedId,
            fromName = "Hidden Resident",
            text = "hi",
            timestampMs = 2L,
        )
        val selfEntry = ChatEntry(
            id = 3L,
            kind = ChatKind.LOCAL,
            fromId = selfId,
            fromName = "My Avatar",
            text = "hi",
            timestampMs = 3L,
        )
        val objectEntry = ChatEntry(
            id = 4L,
            kind = ChatKind.OBJECT_IM,
            fromId = lockObjectId,
            fromName = "Greeter Bot",
            text = "welcome",
            timestampMs = 4L,
        )

        assertEquals("Allowed Friend", policy.redactChatSpeaker(allowedEntry))
        assertEquals("Resident", policy.redactChatSpeaker(blockedEntry))
        assertEquals("My Avatar", policy.redactChatSpeaker(selfEntry))
        assertEquals("Greeter Bot", policy.redactChatSpeaker(objectEntry))

        assertEquals(
            "Allowed Friend | +L$25 | Thanks",
            policy.redactTransactionReceiptSummary(
                counterpartyName = "Allowed Friend",
                signedAmount = "+L$25",
                detailsText = "Thanks",
                targetId = allowedId,
                isResident = true,
            ),
        )
        assertEquals(
            "Resident | +L$25 | Thanks",
            policy.redactTransactionReceiptSummary(
                counterpartyName = "Hidden Resident",
                signedAmount = "+L$25",
                detailsText = "Thanks",
                targetId = blockedId,
                isResident = true,
            ),
        )
        assertEquals(
            "Linden Stipend | +L$300 | Weekly",
            policy.redactTransactionReceiptSummary(
                counterpartyName = "Linden Stipend",
                signedAmount = "+L$300",
                detailsText = "Weekly",
                targetId = null,
                isResident = false,
            ),
        )
    }

    @Test
    fun displayPrivacyOverrideWithoutRlvaStillRedactsAllOtherNames() {
        val policy = DetailInspectorPrivacyPolicy(
            displayPrivacyPolicy = NotificationPrivacyPolicy(hideNames = true, hideLocation = false),
            rlvaPolicy = RlvaPrivacyPolicy.UNRESTRICTED,
            privacyShieldActive = false,
            canShowNearby = true,
            selfId = selfId,
        )

        assertTrue(policy.hideNamesGlobally)
        assertFalse(policy.canShowNameFor(allowedId))
        assertTrue(policy.canShowNameFor(selfId))
        assertEquals("Resident", policy.redactResidentName("Allowed Friend", avatarId = allowedId))
    }
}
