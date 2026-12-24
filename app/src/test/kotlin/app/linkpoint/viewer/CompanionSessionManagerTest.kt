package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.data.SavedAccountProfile
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class CompanionSessionManagerTest {

    private val profileAria = SavedAccountProfile(
        gridKey = Grid.AGNI.key,
        gridLabel = Grid.AGNI.label,
        residentName = "Aria.Trader",
        startLocation = "last",
    )

    private val profileKai = SavedAccountProfile(
        gridKey = Grid.AGNI.key,
        gridLabel = Grid.AGNI.label,
        residentName = "Kai.Builder",
        startLocation = "last",
    )

    private val profileNova = SavedAccountProfile(
        gridKey = Grid.AGNI.key,
        gridLabel = Grid.AGNI.label,
        residentName = "Nova.Host",
        startLocation = "last",
    )

    private class RecordingListener : CompanionEventListener {
        val detachedScopes = mutableListOf<String>()
        val activeCounts = mutableListOf<Int>()
        val incomingIms = mutableListOf<Pair<String, ChatEntry>>()
        val payments = mutableListOf<Pair<String, PaymentNotice>>()
        val offers = mutableListOf<Pair<String, PendingOffer.InventoryOffer>>()
        val groupNotices = mutableListOf<Pair<String, GroupNotice>>()

        override fun onCompanionSessionDetached(accountScope: String) {
            val _ = detachedScopes.add(accountScope)
        }

        override fun onCompanionStateChanged(activeCount: Int) {
            val _ = activeCounts.add(activeCount)
        }

        override fun onCompanionIncomingIm(
            accountScope: String,
            residentName: String,
            entry: ChatEntry,
        ) {
            val _ = incomingIms.add(accountScope to entry)
        }

        override fun onCompanionPaymentNotice(
            accountScope: String,
            residentName: String,
            notice: PaymentNotice,
        ) {
            val _ = payments.add(accountScope to notice)
        }

        override fun onCompanionInventoryOffer(
            accountScope: String,
            residentName: String,
            offer: PendingOffer.InventoryOffer,
            timestampMs: Long,
        ) {
            val _ = offers.add(accountScope to offer)
        }

        override fun onCompanionGroupNotice(
            accountScope: String,
            residentName: String,
            notice: GroupNotice,
        ) {
            val _ = groupNotices.add(accountScope to notice)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun createManager(
        testScope: TestScope,
        primaryScope: () -> String = { "secondlife|primary.resident" },
        listener: CompanionEventListener = RecordingListener(),
        createdSessions: MutableMap<String, ViewerSession> = LinkedHashMap(),
    ): CompanionSessionManager = CompanionSessionManager(
        parentScope = testScope.backgroundScope,
        activePrimaryAccountScope = primaryScope,
        endpointPolicyForGrid = { EndpointPolicy.forGrid(allowsLocal = false) },
        sessionFactory = { _, accountScope, policy, sessionScope ->
            val session = CompanionSessionManager.createHeadlessCompanionSession(
                http = UrlConnectionHttp(endpointPolicy = policy),
                eventQueueHttp = UrlConnectionHttp(endpointPolicy = policy),
                scope = sessionScope,
                endpointPolicy = policy,
            )
            createdSessions[accountScope] = session
            session
        },
        loginAction = { _, _, _, _, _ ->
            kotlinx.coroutines.awaitCancellation()
        },
        listener = listener,
        clock = { 1_700_000_000_000L },
    )

    @Test
    fun startCompanionRespectsMaxTwoConcurrentAlts() = runTest(UnconfinedTestDispatcher()) {
        val manager = createManager(this)

        val first = manager.startCompanion(
            profile = profileAria,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        assertTrue(first is CompanionStartResult.Started)
        assertEquals(1, manager.activeSessionCount())

        val duplicate = manager.startCompanion(
            profile = profileAria,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        assertTrue(duplicate is CompanionStartResult.AlreadyActive)
        assertEquals(1, manager.activeSessionCount())

        val second = manager.startCompanion(
            profile = profileKai,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        assertTrue(second is CompanionStartResult.Started)
        assertEquals(2, manager.activeSessionCount())

        val third = manager.startCompanion(
            profile = profileNova,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        assertEquals(CompanionStartResult.LimitReached, third)
        assertEquals(2, manager.activeSessionCount())

        manager.disconnectAll()
    }

    @Test
    fun startCompanionRejectsPrimaryAccountMissingPasswordAndUnacceptedTos() = runTest(UnconfinedTestDispatcher()) {
        val manager = createManager(
            testScope = this,
            primaryScope = { profileAria.normalizedIdentity() },
        )

        assertEquals(
            CompanionStartResult.MatchesPrimaryAccount,
            manager.startCompanion(
                profile = profileAria,
                grid = Grid.AGNI,
                password = "secret",
                mfaHash = "",
                tosAccepted = true,
            ),
        )

        assertEquals(
            CompanionStartResult.MissingSavedPassword,
            manager.startCompanion(
                profile = profileKai,
                grid = Grid.AGNI,
                password = "   ",
                mfaHash = "",
                tosAccepted = true,
            ),
        )

        assertEquals(
            CompanionStartResult.TermsNotAccepted,
            manager.startCompanion(
                profile = profileKai,
                grid = Grid.AGNI,
                password = "secret",
                mfaHash = "",
                tosAccepted = false,
            ),
        )

        assertEquals(0, manager.activeSessionCount())
    }

    @Test
    fun companionInboxItemsStayStrictlyIsolatedAcrossAlts() = runTest(UnconfinedTestDispatcher()) {
        val listener = RecordingListener()
        val sessions = LinkedHashMap<String, ViewerSession>()
        val manager = createManager(
            testScope = this,
            listener = listener,
            createdSessions = sessions,
        )

        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)

        val ariaSession = requireNotNull(sessions[ariaScope])
        val kaiSession = requireNotNull(sessions[kaiScope])

        setSessionFlow(ariaSession, "_state", ConnectionState.CONNECTED)
        setSessionFlow(kaiSession, "_state", ConnectionState.CONNECTED)

        val lunaId = UUID.randomUUID()
        val imForAria = ChatEntry(
            id = 101L,
            fromId = lunaId,
            fromName = "Luna.Sterling",
            text = "Hey Aria, are the new hair packs listed?",
            kind = ChatKind.IM,
            timestampMs = 1_700_000_010_000L,
        )
        val paymentForAria = PaymentNotice(
            id = 501L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Marcus.Vane",
            isResident = true,
            amount = 1500,
            description = "Purchased Cybernetic Wing Pack",
            timestampMs = 1_700_000_020_000L,
        )
        val offerForAria = PendingOffer.InventoryOffer(
            id = UUID.randomUUID(),
            fromName = "Sora.K",
            text = "Sora.K offered 'Mesh Jacket Demo'",
            fromId = UUID.randomUUID(),
            assetType = 6,
        )
        val noticeForKai = GroupNotice(
            id = UUID.randomUUID(),
            groupId = UUID.randomUUID(),
            groupName = "Builders Guild",
            senderName = "Mod.Elena",
            subject = "Region Restart in 10 mins",
            body = "Please save your prims.",
            timestampMs = 1_700_000_030_000L,
        )

        setSessionFlow(ariaSession, "_chat", listOf(imForAria))
        setSessionFlow(ariaSession, "_paymentNotices", listOf(paymentForAria))
        setSessionFlow(ariaSession, "_offers", listOf<PendingOffer>(offerForAria))
        setSessionFlow(kaiSession, "_groupNotices", listOf(noticeForKai))

        val ariaState = manager.companionAlts.value.first { it.accountScope == ariaScope }
        val kaiState = manager.companionAlts.value.first { it.accountScope == kaiScope }

        assertEquals(3, ariaState.items.size)
        assertEquals(3, ariaState.unreadCount)
        assertEquals(lunaId, ariaState.selectedReplyPeerId)
        assertEquals("Luna.Sterling", ariaState.selectedReplyPeerName)
        assertTrue(ariaState.items.any { it is CompanionInboxItem.InstantMessage })
        assertTrue(ariaState.items.any { it is CompanionInboxItem.Payment })
        assertTrue(ariaState.items.any { it is CompanionInboxItem.InventoryOffer })
        assertFalse(ariaState.items.any { it is CompanionInboxItem.GroupNoticeItem })

        assertEquals(1, kaiState.items.size)
        assertEquals(1, kaiState.unreadCount)
        assertTrue(kaiState.items.single() is CompanionInboxItem.GroupNoticeItem)
        assertNull(kaiState.selectedReplyPeerId)

        assertEquals(listOf(ariaScope to imForAria), listener.incomingIms)
        assertEquals(listOf(ariaScope to paymentForAria), listener.payments)
        assertEquals(listOf(ariaScope to offerForAria), listener.offers)
        assertEquals(listOf(kaiScope to noticeForKai), listener.groupNotices)

        manager.markAltRead(ariaScope)
        val ariaAfterRead = manager.companionAlts.value.first { it.accountScope == ariaScope }
        assertEquals(0, ariaAfterRead.unreadCount)

        manager.disconnectAll()
    }

    @Test
    fun disconnectCompanionCleansUpOnlyTargetAlt() = runTest(UnconfinedTestDispatcher()) {
        val listener = RecordingListener()
        val manager = createManager(testScope = this, listener = listener)
        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()

        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)
        assertEquals(2, manager.activeSessionCount())

        manager.disconnectCompanion(ariaScope)

        assertEquals(1, manager.activeSessionCount())
        assertEquals(listOf(kaiScope), manager.companionAlts.value.map { it.accountScope })
        assertEquals(listOf(ariaScope), listener.detachedScopes)

        val third = manager.startCompanion(profileNova, Grid.AGNI, "secret", "", true)
        assertTrue(third is CompanionStartResult.Started)
        assertEquals(2, manager.activeSessionCount())
        assertNotNull(manager.companionAlts.value.firstOrNull { it.accountScope == profileNova.normalizedIdentity() })

        manager.disconnectAll()
    }
}
