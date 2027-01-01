package app.linkpoint.viewer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.OocBracketStyle
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.PersonaChatRange
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.data.RoleplayPersonaStoreState
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.getLastLogoffEpochSec
import app.linkpoint.viewer.data.removeSavedAccount
import app.linkpoint.viewer.data.saveRoleplayPersonas
import app.linkpoint.viewer.data.setLastLogoffEpochSec
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.ui.LocalChatRange
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostRoleplayIsolationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(host: ViewerHost, fieldName: String, value: T) {
        val field = host.session.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(host.session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun awaitGridCacheIdleBlocking(host: ViewerHost) {
        // INSTRUMENTATION_TEST runs the Android main looper independently of this
        // test thread; the bounded suspend join needs no detached IO worker.
        runBlocking { withTimeout(10_000L) { host.awaitGridCacheIdle() } }
    }

    private fun setSessionSelfId(host: ViewerHost, selfId: UUID) {
        val field = host.session.javaClass.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(host.session, selfId)
    }

    private fun setConnectionStateAndAwait(host: ViewerHost, state: ConnectionState) {
        if (host.session.state.value == state) return
        val before = host.sessionStateCollectorProcessedCountForTesting.value
        setSessionFlow(host, "_state", state)
        runBlocking {
            withTimeout(10_000L) {
                val _ = host.sessionStateCollectorProcessedCountForTesting.first { it > before }
            }
        }
    }

    // Roleplay personas are account-scoped: save/activate only take effect
    // inside a connected scope for the current avatar on the active grid.
    // Establish that scope the way production does (selfId + CONNECTED,
    // collector load, then explicit load) before mutating personas.
    private fun establishRoleplayScope(host: ViewerHost, avatarId: UUID) {
        setSessionSelfId(host, avatarId)
        setConnectionStateAndAwait(host, ConnectionState.CONNECTED)
        host.loadRoleplayPersonasForAvatar(avatarId)
    }

    @Test
    fun disconnectResetsAllSixRoleplayFlowsAndClearsSessionOocOptions() {
        val app = ApplicationProvider.getApplicationContext<BaseTestViewerHostApp>()
        val host = app.host

        establishRoleplayScope(host, UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-222222222222"))
        val persona = RoleplayPersona(
            id = "agni-rp",
            displayName = "Agni Persona",
            defaultChatRange = PersonaChatRange.SHOUT,
            oocBracketStyle = OocBracketStyle.DOUBLE_BRACKET,
        )
        host.saveRoleplayPersona(persona)
        host.activateRoleplayPersona(persona)
        host.setRoleplayOocMode(true)
        runBlocking {
            withTimeout(5_000L) {
                val _ = host.roleplaySwitchStatus.first { it != null }
            }
        }

        assertEquals(listOf(persona), host.roleplayPersonas.value)
        assertEquals(persona.id, host.activeRoleplayPersonaId.value)
        assertTrue(host.roleplayOocMode.value)
        assertEquals(OocBracketStyle.DOUBLE_BRACKET, host.roleplayOocStyle.value)
        assertEquals(LocalChatRange.SHOUT, host.localChatRange.value)
        assertTrue(host.session.chatOutboundOptions.wrapOutgoingOoc)
        assertEquals(OocBracketStyle.DOUBLE_BRACKET, host.session.chatOutboundOptions.oocBracketStyle)

        // Await the collector fully processing DISCONNECTED so the assertions
        // below cannot observe the reset mid-flight.
        setConnectionStateAndAwait(host, ConnectionState.DISCONNECTED)

        assertTrue(host.roleplayPersonas.value.isEmpty())
        assertNull(host.activeRoleplayPersonaId.value)
        assertFalse(host.roleplayOocMode.value)
        assertEquals(OocBracketStyle.DOUBLE_PAREN, host.roleplayOocStyle.value)
        assertEquals(LocalChatRange.SAY, host.localChatRange.value)
        assertNull(host.roleplaySwitchStatus.value)
        assertFalse(host.session.chatOutboundOptions.wrapOutgoingOoc)
        assertEquals(OocBracketStyle.DOUBLE_PAREN, host.session.chatOutboundOptions.oocBracketStyle)
    }

    @Test
    fun gridSwitchClearsRoleplayFlowsAndReconnectWithoutActivePersonaResetsDefaults() {
        val app = ApplicationProvider.getApplicationContext<BaseTestViewerHostApp>()
        val host = app.host
        val avatarId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-111111111111")

        setConnectionStateAndAwait(host, ConnectionState.DISCONNECTED)
        host.selectActiveGrid(Grid.AGNI.key)
        awaitGridCacheIdleBlocking(host)

        val agniPersona = RoleplayPersona(
            id = "agni-1",
            displayName = "Agni Character",
            defaultChatRange = PersonaChatRange.WHISPER,
            oocBracketStyle = OocBracketStyle.DOUBLE_BRACKET,
        )
        host.prefs.saveRoleplayPersonas(
            avatarId = avatarId,
            state = RoleplayPersonaStoreState(activePersonaId = agniPersona.id, personas = listOf(agniPersona)),
            gridScope = host.activeGridCacheKey.value,
        )
        establishRoleplayScope(host, avatarId)
        host.setRoleplayOocMode(true)
        host.activateRoleplayPersona(agniPersona)
        runBlocking {
            withTimeout(5_000L) {
                val _ = host.roleplaySwitchStatus.first { it != null }
            }
        }

        assertEquals(listOf(agniPersona), host.roleplayPersonas.value)
        assertTrue(host.session.chatOutboundOptions.wrapOutgoingOoc)

        // Disconnect clears the Agni roleplay scope; switching to Aditi while
        // disconnected then moves the cache namespace without reviving it.
        setConnectionStateAndAwait(host, ConnectionState.DISCONNECTED)
        host.selectActiveGrid(Grid.ADITI.key)
        awaitGridCacheIdleBlocking(host)

        assertTrue(host.roleplayPersonas.value.isEmpty())
        assertNull(host.activeRoleplayPersonaId.value)
        assertFalse(host.roleplayOocMode.value)
        assertEquals(OocBracketStyle.DOUBLE_PAREN, host.roleplayOocStyle.value)
        assertEquals(LocalChatRange.SAY, host.localChatRange.value)
        assertNull(host.roleplaySwitchStatus.value)
        assertFalse(host.session.chatOutboundOptions.wrapOutgoingOoc)
        assertEquals(OocBracketStyle.DOUBLE_PAREN, host.session.chatOutboundOptions.oocBracketStyle)

        // Reconnect on Grid B (Aditi), mutate state, then reload with no
        // active persona: all defaults must be restored.
        establishRoleplayScope(host, avatarId)
        host.setRoleplayOocMode(true)
        host.setRoleplayOocStyle(OocBracketStyle.DOUBLE_BRACKET)
        host.setLocalChatRange(LocalChatRange.SHOUT)
        host.loadRoleplayPersonasForAvatar(avatarId)

        assertTrue(host.roleplayPersonas.value.isEmpty())
        assertNull(host.activeRoleplayPersonaId.value)
        assertFalse(host.roleplayOocMode.value)
        assertEquals(OocBracketStyle.DOUBLE_PAREN, host.roleplayOocStyle.value)
        assertEquals(LocalChatRange.SAY, host.localChatRange.value)
        assertNull(host.roleplaySwitchStatus.value)
        assertFalse(host.session.chatOutboundOptions.wrapOutgoingOoc)
        assertEquals(OocBracketStyle.DOUBLE_PAREN, host.session.chatOutboundOptions.oocBracketStyle)
    }

    @Test
    fun removeSavedAccountClearsRoleplayStateAndDeletesLogoffTimestampOnlyForRemovedAccount() {
        val app = ApplicationProvider.getApplicationContext<BaseTestViewerHostApp>()
        val host = app.host
        val sp = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)

        setConnectionStateAndAwait(host, ConnectionState.DISCONNECTED)
        host.selectActiveGrid(Grid.AGNI.key)
        awaitGridCacheIdleBlocking(host)

        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val aliceAgni = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val bobAgni = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident")
        val _ = host.prefs.upsertSavedAccount(aliceAgni)
        val _ = host.prefs.upsertSavedAccount(bobAgni)

        val aliceScope = host.prefs.canonicalAccountScope(aliceAgni.gridKey, aliceAgni.residentName)
        val bobScope = host.prefs.canonicalAccountScope(bobAgni.gridKey, bobAgni.residentName)
        host.prefs.setLastLogoffEpochSec(aliceScope, 1_750_000_000L)
        host.prefs.setLastLogoffEpochSec(bobScope, 1_750_000_123L)
        val aliceLogoffKey = "last_logoff_epoch_sec_v1_${ChatLogStore.sanitizeKey(aliceScope)}"
        val bobLogoffKey = "last_logoff_epoch_sec_v1_${ChatLogStore.sanitizeKey(bobScope)}"
        assertTrue(sp.contains(aliceLogoffKey))
        assertTrue(sp.contains(bobLogoffKey))

        val persona = RoleplayPersona(
            id = "alice-rp",
            displayName = "Alice RP",
            defaultChatRange = PersonaChatRange.SHOUT,
            oocBracketStyle = OocBracketStyle.DOUBLE_BRACKET,
        )
        establishRoleplayScope(host, UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-333333333333"))
        host.saveRoleplayPersona(persona)
        host.activateRoleplayPersona(persona)
        host.setRoleplayOocMode(true)
        runBlocking {
            withTimeout(5_000L) {
                val _ = host.roleplaySwitchStatus.first { it != null }
            }
        }

        // Removing an inactive account must keep active roleplay state and Alice's logoff timestamp.
        host.removeSavedAccount(bobAgni)
        assertFalse("Removed inactive account logoff timestamp must be deleted", sp.contains(bobLogoffKey))
        assertTrue("Active account logoff timestamp must remain", sp.contains(aliceLogoffKey))
        assertEquals(listOf(persona), host.roleplayPersonas.value)
        assertTrue(host.roleplayOocMode.value)

        // Removing the active account must clear all six roleplay flows, session OOC options, and Alice's logoff timestamp.
        host.removeSavedAccount(aliceAgni)
        assertFalse("Active account logoff timestamp must be deleted", sp.contains(aliceLogoffKey))
        assertNull(host.prefs.getLastLogoffEpochSec(aliceScope))
        assertTrue(host.roleplayPersonas.value.isEmpty())
        assertNull(host.activeRoleplayPersonaId.value)
        assertFalse(host.roleplayOocMode.value)
        assertEquals(OocBracketStyle.DOUBLE_PAREN, host.roleplayOocStyle.value)
        assertEquals(LocalChatRange.SAY, host.localChatRange.value)
        assertNull(host.roleplaySwitchStatus.value)
        assertFalse(host.session.chatOutboundOptions.wrapOutgoingOoc)
        assertEquals(OocBracketStyle.DOUBLE_PAREN, host.session.chatOutboundOptions.oocBracketStyle)
    }

    @Test
    fun initialDisconnectedStartupDoesNotWipePreConnectRoleplayPersonas() {
        val app = ApplicationProvider.getApplicationContext<BaseTestViewerHostApp>()
        val host = app.host
        val avatarId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-444444444444")
        val persona = RoleplayPersona(
            id = "pre-connect-rp",
            displayName = "Pre-Connect Persona",
            defaultChatRange = PersonaChatRange.SAY,
            oocBracketStyle = OocBracketStyle.DOUBLE_PAREN,
        )

        // Persist a persona for this avatar/grid, then run the disconnected
        // startup path. Personas are account-scoped, so nothing loads (or is
        // wiped) before connect; the persisted persona must survive and load
        // once the connected scope is established.
        setConnectionStateAndAwait(host, ConnectionState.DISCONNECTED)
        host.selectActiveGrid(Grid.AGNI.key)
        awaitGridCacheIdleBlocking(host)
        host.prefs.saveRoleplayPersonas(
            avatarId = avatarId,
            state = RoleplayPersonaStoreState(activePersonaId = null, personas = listOf(persona)),
            gridScope = host.activeGridCacheKey.value,
        )
        awaitGridCacheIdleBlocking(host)
        assertTrue(host.roleplayPersonas.value.isEmpty())

        establishRoleplayScope(host, avatarId)
        assertEquals(listOf(persona), host.roleplayPersonas.value)
    }
}
