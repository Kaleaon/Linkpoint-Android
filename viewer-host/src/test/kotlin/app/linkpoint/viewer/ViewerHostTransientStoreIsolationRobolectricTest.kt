package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.WebViewProfileBackend
import app.linkpoint.viewer.ui.NotecardEditorSessionSnapshot
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ViewerHostTransientStoreIsolationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("transient_isolation_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { createdHosts += it }
    }

    private fun seedAllSixTransientUserStores(
        host: ViewerHost,
        peerId: UUID,
        scriptItemId: UUID,
        share: PendingInboundTextShare,
    ) {
        host.chatDrafts.setDraft(ChatDraftKey.Local, "unsaved local draft")
        host.chatDrafts.setDraft(ChatDraftKey.Im(peerId), "unsaved im draft")
        host.scriptEditorDrafts.put(scriptItemId, "default { state_entry() { llSay(0, \"draft\"); } }")
        host.notecardEditorSessions.put(
            "edit:$scriptItemId",
            NotecardEditorSessionSnapshot(
                initialText = "initial notecard",
                body = "unsaved notecard draft",
            ),
        )
        host.chatSentHistory.record(ChatDraftKey.Local, "prior sent line")
        host.dismissedImThreads.dismiss(peerId, 1_000L)
        host.chatNavigationState.openImPeer(peerId, "Prior Peer")
        host.pendingInboundTextShare.value = share
    }

    private fun assertAllFiveChatAndScriptStoresCleared(
        host: ViewerHost,
        peerId: UUID,
        scriptItemId: UUID,
    ) {
        assertEquals("", host.chatDrafts.draftFor(ChatDraftKey.Local))
        assertEquals("", host.chatDrafts.draftFor(ChatDraftKey.Im(peerId)))
        assertNull(host.scriptEditorDrafts.get(scriptItemId))
        assertEquals(0, host.scriptEditorDrafts.entryCount)
        assertEquals(0, host.scriptEditorDrafts.retainedBytes)
        assertNull(host.notecardEditorSessions.get("edit:$scriptItemId"))
        assertEquals(0, host.notecardEditorSessions.entryCount)
        assertEquals(0, host.notecardEditorSessions.retainedBytes)
        assertTrue(host.chatSentHistory.historyFor(ChatDraftKey.Local).isEmpty())
        assertTrue(host.dismissedImThreads.dismissedAtMs.value.isEmpty())
        assertNull(host.chatNavigationState.state.value.activeImPeer)
    }

    @Test
    fun unexpectedDisconnectPreservesAllSixTransientUserStoresAndDisconnectNotice() {
        val host = createHost("unexpected_disconnect_preserves_stores")
        val peerId = UUID.randomUUID()
        val scriptItemId = UUID.randomUUID()
        val share = PendingInboundTextShare(
            text = "hello from share",
            directShareTarget = DirectShareTarget.PrivateIm(peerId),
            gridScope = Grid.AGNI.key,
        )
        seedAllSixTransientUserStores(host, peerId, scriptItemId, share)
        val notice = DisconnectNotice(reason = "Timed out", regionName = "Agni")
        host.lastDisconnectNotice.value = notice

        host.clearSessionTransientStateBridge(userInitiated = false)

        assertEquals(notice, host.lastDisconnectNotice.value)
        assertEquals("unsaved local draft", host.chatDrafts.draftFor(ChatDraftKey.Local))
        assertEquals("unsaved im draft", host.chatDrafts.draftFor(ChatDraftKey.Im(peerId)))
        assertNotNull(host.scriptEditorDrafts.get(scriptItemId))
        assertNotNull(host.notecardEditorSessions.get("edit:$scriptItemId"))
        assertEquals(listOf("prior sent line"), host.chatSentHistory.historyFor(ChatDraftKey.Local))
        assertTrue(host.dismissedImThreads.dismissedAtMs.value.containsKey(peerId))
        assertEquals(peerId, host.chatNavigationState.state.value.activeImPeer?.peerId)
        assertEquals(share, host.pendingInboundTextShare.value)
    }

    @Test
    fun enterWorldClearsAllSixTransientUserStoresWhilePreservingDisconnectNotice() {
        val host = createHost("enter_world_clears_stores")
        val peerId = UUID.randomUUID()
        val scriptItemId = UUID.randomUUID()
        val share = PendingInboundTextShare(
            text = "grid-bound share",
            directShareTarget = DirectShareTarget.PrivateIm(peerId),
            gridScope = Grid.AGNI.key,
        )
        seedAllSixTransientUserStores(host, peerId, scriptItemId, share)
        val notice = DisconnectNotice(reason = "Previous disconnect", regionName = "Agni")
        host.lastDisconnectNotice.value = notice

        host.enterWorld(Grid.MY_WORLD, "Explorer")
        try {
            assertAllFiveChatAndScriptStoresCleared(host, peerId, scriptItemId)
            assertNull(host.pendingInboundTextShare.value)
            assertEquals(notice, host.lastDisconnectNotice.value)
        } finally {
            host.leaveWorld()
        }
    }

    @LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
    @Test
    fun switchActiveGridCacheClearsSessionScopedStoresWhilePreservingDisconnectedGenericShare() {
        val host = createHost("grid_switch_clears_session_stores")
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = object : WebViewProfileBackend {
            override fun isMultiProfileSupported(): Boolean = true
            override fun setProfile(webView: WebView, profileName: String) = Unit
            override fun getAllProfileNames(): List<String> = emptyList()
            override fun clearProfileData(profileName: String) = Unit
            override fun deleteProfile(profileName: String): Boolean = false
            override fun clearDefaultProfileData() = Unit
            override fun clearWebViewHttpCache(webView: WebView) = Unit
        }
        try {
            val targetGrid = if (host.caches.activeGridKey() == Grid.OSGRID.key) Grid.ADITI else Grid.OSGRID
            val peerId = UUID.randomUUID()
            val scriptItemId = UUID.randomUUID()
            val notice = DisconnectNotice(reason = "Dropped", regionName = "Sandbox")
            host.lastDisconnectNotice.value = notice

            // 1. Session-scoped share (Direct Share target) is cleared on grid switch.
            seedAllSixTransientUserStores(
                host = host,
                peerId = peerId,
                scriptItemId = scriptItemId,
                share = PendingInboundTextShare(
                    text = "direct share for old grid",
                    directShareTarget = DirectShareTarget.PrivateIm(peerId),
                    gridScope = host.caches.activeGridKey(),
                ),
            )
            runBlocking { withTimeout(10_000L) { host.switchActiveGridCache(targetGrid) } }

            assertAllFiveChatAndScriptStoresCleared(host, peerId, scriptItemId)
            assertNull(host.pendingInboundTextShare.value)
            assertEquals(notice, host.lastDisconnectNotice.value)

            // 2. Disconnected generic plain-text share (no directShareTarget, no gridScope) is preserved.
            val nextGrid = if (targetGrid == Grid.OSGRID) Grid.AGNI else Grid.OSGRID
            val genericShare = PendingInboundTextShare(text = "generic login-screen share")
            seedAllSixTransientUserStores(
                host = host,
                peerId = peerId,
                scriptItemId = scriptItemId,
                share = genericShare,
            )
            runBlocking { withTimeout(10_000L) { host.switchActiveGridCache(nextGrid) } }

            assertAllFiveChatAndScriptStoresCleared(host, peerId, scriptItemId)
            assertEquals(genericShare, host.pendingInboundTextShare.value)
        } finally {
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun flushPendingInboundActionsOnConnectValidatesDirectShareGridScope() {
        val host = createHost("flush_direct_share_grid_scope")
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()

        // Mismatched grid scope: Direct Share queued for Agni must be discarded when connected to OSGrid.
        host.activeSessionGridKey = Grid.OSGRID.key
        host.pendingInboundTextShare.value = PendingInboundTextShare(
            text = "secret for agni peer",
            directShareTarget = DirectShareTarget.PrivateIm(peerA),
            gridScope = Grid.AGNI.key,
        )
        host.flushPendingInboundActionsOnConnect()
        assertNull(host.pendingInboundTextShare.value)
        assertEquals("", host.chatDrafts.draftFor(ChatDraftKey.Im(peerA)))
        assertNull(host.imTarget.value)

        // Missing grid scope on Direct Share: fail-closed and discard.
        host.pendingInboundTextShare.value = PendingInboundTextShare(
            text = "unscoped direct share",
            directShareTarget = DirectShareTarget.PrivateIm(peerA),
            gridScope = null,
        )
        host.flushPendingInboundActionsOnConnect()
        assertNull(host.pendingInboundTextShare.value)
        assertEquals("", host.chatDrafts.draftFor(ChatDraftKey.Im(peerA)))

        // Matching grid scope: Direct Share is applied to chatDrafts and imTarget.
        host.activeSessionGridKey = Grid.OSGRID.key
        host.pendingInboundTextShare.value = PendingInboundTextShare(
            text = "valid osgrid direct share",
            directShareTarget = DirectShareTarget.PrivateIm(peerB),
            gridScope = "  OSGRID  ",
        )
        host.flushPendingInboundActionsOnConnect()
        assertNull(host.pendingInboundTextShare.value)
        assertEquals("valid osgrid direct share", host.chatDrafts.draftFor(ChatDraftKey.Im(peerB)))
        assertEquals(peerB, host.imTarget.value?.first)
    }

    @Test
    fun handleDirectShareAndGenericSharePopulateExpectedGridScope() {
        val host = createHost("share_grid_scope_population")
        val peerId = UUID.randomUUID()
        host.activeSessionGridKey = Grid.AGNI.key

        // Disconnected generic share has null gridScope so LoginScreen grid changes preserve it.
        host.handleInboundSharedText(text = "plain login share")
        val generic = host.pendingInboundTextShare.value
        assertNotNull(generic)
        assertNull(generic?.gridScope)
        assertNull(generic?.directShareTarget)

        // Direct Share always records the active grid scope when queued while disconnected.
        host.handleDirectShareText(
            target = DirectShareTarget.PrivateIm(peerId),
            text = "direct share while disconnected",
        )
        val direct = host.pendingInboundTextShare.value
        assertNotNull(direct)
        assertEquals(Grid.AGNI.key, direct?.gridScope)
        assertEquals(DirectShareTarget.PrivateIm(peerId), direct?.directShareTarget)
    }

    @Test
    fun trimMemoryProtectsActiveNotecardSessionAndEvictsInactiveSnapshots() {
        val host = createHost("notecard_session_trim_memory")
        val activeKey = "edit:${UUID.randomUUID()}"
        val inactiveKey = "edit:${UUID.randomUUID()}"
        host.notecardEditorSessions.put(
            activeKey,
            NotecardEditorSessionSnapshot(initialText = "active", body = "active body"),
        )
        host.notecardEditorSessions.put(
            inactiveKey,
            NotecardEditorSessionSnapshot(initialText = "inactive", body = "inactive body"),
        )
        host.notecardEditorSessions.markActive(activeKey)

        host.trimMemory(MemoryTrimTier.AGGRESSIVE)

        assertNotNull(host.notecardEditorSessions.get(activeKey))
        assertNull(host.notecardEditorSessions.get(inactiveKey))
        assertEquals(1, host.notecardEditorSessions.entryCount)
    }
}
