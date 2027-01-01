package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.savePasswordEnabled
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.ui.ActiveWorldTool
import app.linkpoint.viewer.ui.WorldHudOverlayState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Unit and source-contract tests verifying:
 * - [ViewerHost.switchToSavedAccount] teardown parity with [ViewerHost.logout] via shared
 *   `clearSessionTransientState(userInitiated: Boolean)` helper.
 * - Unexpected `ConnectionState.DISCONNECTED` invokes `clearSessionTransientState(userInitiated = false, clearOutboundChat = false)`
 *   so incoming voice-call notifications are dismissed without clearing `lastDisconnectNotice`.
 * - `WorldScreen.kt` clears region-scoped overlays on region crossing (without clearing on initial
 *   null-to-first-region login emission), resets all transient overlays on disconnect/logout,
 *   auto-dismisses `captureStatus` after 4 seconds once capture completes, and exposes a 48dp
 *   manual dismiss `IconButton` on `TopCenterBannerKind.CAPTURE_STATUS`.
 */
class SessionTeardownAndWorldLifecycleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun defaultWorldHudOverlayStateClearsAllTransientOverlays() {
        val reset = WorldHudOverlayState()
        assertEquals(ActiveWorldTool.NONE, reset.activeTool)
        assertFalse(reset.hasSelectedPick)
        assertFalse(reset.camControlsExpanded)
        assertFalse(reset.showHoverPopover)
        assertFalse(reset.hudMenuOpen)
        assertFalse(reset.hudEditLayoutMode)
        assertFalse(reset.diagnosticPickMode)
        assertFalse(reset.anyTransientOverlayOpen)
    }

    @Test
    fun switchToSavedAccountHasFullTeardownParityWithLogout() {
        val hostSrc = loadPackage("viewer-host", "app.linkpoint.viewer")

        val helperStart = hostSrc.indexOf("internal fun ViewerHost.clearSessionTransientStateImpl(")
        assertTrue("ViewerHost must define clearSessionTransientStateImpl", helperStart >= 0)
        val logoutStart = hostSrc.indexOf("internal fun ViewerHost.logoutImpl()", helperStart)
        assertTrue("ViewerHost must define logoutImpl()", logoutStart > helperStart)
        val helperBody = hostSrc.substring(helperStart, logoutStart)

        assertTrue(
            "clearSessionTransientState must guard userInitiatedLogout and lastDisconnectNotice behind if (userInitiated)",
            listOf(
                "if (userInitiated)",
                "userInitiatedLogout = true",
                "lastDisconnectNotice.value = null",
                "if (clearTransientUserStores)",
                "chatDrafts.clearAll()",
                "scriptEditorDrafts.clear()",
                "notecardEditorSessions.clear()",
                "chatSentHistory.clearAll()",
                "dismissedImThreads.clearAll()",
                "chatNavigationState.clearAll()",
            ).all { helperBody.contains(it) },
        )
        for (requiredStatement in listOf(
            "activeBeacon.value = null",
            "focusCameraTarget.value = null",
            "paymentTarget.value = null",
            "profileTarget.value = null",
            "imTarget.value = null",
            "pendingInventoryReveal.value = null",
            "abuseReportTarget.value = null",
            "groupTarget.value = null",
            "groupNoticeTarget.value = null",
            "peopleHubTab.value = null",
            "pendingTeleportPrompt.value = null",
            "pendingMapDestination.value = null",
            "pendingChatCommandPrompt.value = null",
            "pendingEepEditorSettingsItem.value = null",
            "pendingOpenEepEditor.value = false",
            "lastCapturedSnapshot.value = null",
            "groupInspectorJob?.cancel()",
            "groupInspectorState.value = null",
            "parcelInspectorJob?.cancel()",
            "parcelInspectorState.value = null",
            "notificationDrawerOpen.value = false",
            "placesDrawerOpen.value = false",
            "clearAccountScopedState()",
            "pendingMapRegionQuery.value = null",
            "notificationPresentation.reset()",
            "backgroundNotifications.cancelPrimaryBackgroundNotifications()",
            "chatTranslationController.resetSessionState()",
            "mcpPolicy.resetSessionState(",
            "mcpApprovalNotifications.cancelForSessionReset()",
            "VoiceCallNotifications.dismissIncomingCall(app)",
            "subViews.reset()",
        )) {
            assertTrue(
                "clearSessionTransientState must execute `$requiredStatement`",
                helperBody.contains(requiredStatement),
            )
        }

        // switchToSavedAccount() delegates to the switchToSavedAccountImpl
        // extension, which clears transient state via the bridge.
        val switchBody = KotlinPackageSourceLookup.readDeclarationBlock(
            "viewer-host",
            "app.linkpoint.viewer",
            "switchToSavedAccountImpl",
        )
        assertTrue(
            "switchToSavedAccount() must invoke clearSessionTransientStateBridge(userInitiated = true)",
            switchBody.contains("clearSessionTransientStateBridge(userInitiated = true)"),
        )
        assertTrue(
            "switchToSavedAccount() must call clearSessionTransientStateBridge(userInitiated = true) before session.logout()",
            switchBody.indexOf("clearSessionTransientStateBridge(userInitiated = true)") <
                switchBody.indexOf("session.logout()"),
        )
    }

    @Test
    fun unexpectedDisconnectDismissesIncomingVoiceCallWhilePreservingDisconnectNotice() {
        val hostSrc = loadPackage("viewer-host", "app.linkpoint.viewer")

        val disconnectedBody = sliceBetween(
            hostSrc,
            "if (st == ConnectionState.DISCONNECTED) {",
            "wasConnected = false",
        )

        for (requiredStatement in listOf(
            "VoiceCallNotifications.dismissIncomingCall(app)",
            "mcpPolicy.resetSessionState(",
            "mcpApprovalNotifications.cancelForSessionReset()",
            "if (!willAutoReconnect) {",
            "backgroundNotifications.failTrackedDirectRepliesAfter(drainedQueuedIds)",
            "clearSessionTransientStateBridge(userInitiated = false, clearOutboundChat = false)",
        )) {
            assertTrue(
                "ConnectionState.DISCONNECTED handler must invoke `$requiredStatement`",
                disconnectedBody.contains(requiredStatement),
            )
        }
        assertFalse(
            "ConnectionState.DISCONNECTED handler must not clear lastDisconnectNotice directly",
            disconnectedBody.contains("lastDisconnectNotice.value = null"),
        )
        assertTrue(
            "Unexpected disconnect notice guard must remain gated on !userInitiatedLogout",
            hostSrc.contains("if (!userInitiatedLogout) {\n                        lastDisconnectNotice.value = DisconnectNotice("),
        )
    }

    @Test
    fun loginSessionChangedInvokesClearSessionTransientState() {
        val hostSrc = loadPackage("viewer-host", "app.linkpoint.viewer")
        val sessionChangedBody = sliceBetween(
            hostSrc,
            "if (sessionChanged) {",
            "val clearTransientForRelog =",
        )
        assertTrue(
            "login() must invoke clearSessionTransientStateImpl(userInitiated = false, clearTransientUserStores = true) when sessionChanged is true",
            sessionChangedBody.contains("clearSessionTransientStateImpl(userInitiated = false, clearTransientUserStores = true)"),
        )
    }

    @Test
    fun worldScreenClearsRegionOverlaysOnRegionChangeAndAllTransientOverlaysOnDisconnect() {
        val worldSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(
            "WorldScreen must collect host.session.region",
            worldSrc.contains("host.session.region.collectAsStateWithLifecycle()"),
        )
        assertTrue(
            "WorldScreen must key region-crossing LaunchedEffect on regionId and handle",
            worldSrc.contains("val currentRegionId = currentRegion?.regionId") &&
                worldSrc.contains("val currentRegionHandle = currentRegion?.handle") &&
                worldSrc.contains("LaunchedEffect(currentRegionId, currentRegionHandle)"),
        )

        val regionEffectStart = worldSrc.indexOf("LaunchedEffect(currentRegionId, currentRegionHandle)")
        val disconnectEffectStart = worldSrc.indexOf("LaunchedEffect(connectionState)", regionEffectStart)
        val regionEffectBody = worldSrc.substring(regionEffectStart, disconnectEffectStart)

        assertTrue(
            "Region-crossing effect must ignore initial null-to-first-region emission",
            regionEffectBody.contains("previous != null"),
        )
        for (reset in listOf(
            "selectedPick = null",
            "sharedMediaTarget = null",
            "buildStudioTarget = null",
            "buildMultiSelectMode = false",
            "buildMultiSelectedIds = emptyList()",
            "quickTouchBanner = null",
            "activeTool == ActiveWorldTool.BUILD_STUDIO",
        )) {
            assertTrue("Region-crossing effect must clear `$reset`", regionEffectBody.contains(reset))
        }

        val captureEffectStart = worldSrc.indexOf("AccessibleAutoDismissEffect(\n        key = captureStatus,", disconnectEffectStart)
        assertTrue("WorldScreen must define captureStatus AccessibleAutoDismissEffect", captureEffectStart > disconnectEffectStart)
        val disconnectEffectBody = worldSrc.substring(disconnectEffectStart, captureEffectStart)

        for (reset in listOf(
            "ConnectionState.DISCONNECTED || connectionState == ConnectionState.LOGGING_OUT",
            "applyOverlayState(WorldHudOverlayState(), nextPick = null)",
            "buildStudioTarget = null",
            "buildMultiSelectMode = false",
            "buildMultiSelectedIds = emptyList()",
            "sharedMediaTarget = null",
            "quickTouchBanner = null",
            "hudPanExpanded = false",
            "clearSnapshotPreview()",
            "captureStatus = null",
            "movementPadRevealed = false",
        )) {
            assertTrue("Disconnect/logout effect must reset `$reset`", disconnectEffectBody.contains(reset))
        }

        val clearSnapshotBody = sliceBetween(
            worldSrc,
            "fun clearSnapshotPreview() {",
            "var isHidingCaptureOverlaysForSnapshot",
        )
        for (snapshotReset in listOf(
            "showSnapshotPreview = false",
            "snapshotPreviewBitmap = null",
        )) {
            assertTrue("clearSnapshotPreview() must reset `$snapshotReset`", clearSnapshotBody.contains(snapshotReset))
        }
    }

    @Test
    fun worldScreenCaptureStatusAutoDismissesAfterFourSecondsAndSupportsManualDismiss() {
        val worldSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        val captureEffectStart = worldSrc.indexOf("AccessibleAutoDismissEffect(\n        key = captureStatus,")
        val rlvaEffectStart = worldSrc.indexOf(
            "LaunchedEffect(renderer, rlvaEnabled, rlvaRestrictions, camMode, showHudsInMouselook)",
            captureEffectStart,
        )
        val captureEffectBody = worldSrc.substring(captureEffectStart, rlvaEffectStart)

        assertTrue(
            "Capture status auto-dismiss must guard on !captureStatus.isNullOrBlank() && !capturingPhoto && !capturing360",
            captureEffectBody.contains("!captureStatus.isNullOrBlank() && !capturingPhoto && !capturing360"),
        )
        assertTrue(
            "Capture status auto-dismiss must use AccessibleAutoDismissEffect with 4s base timeout before clearing",
            captureEffectBody.contains("baseTimeoutMs = 4_000L") && captureEffectBody.contains("captureStatus = null"),
        )

        val bannerSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val bannerStart = bannerSrc.indexOf("internal fun WorldCaptureStatusBanner(")
        val bannerEnd = bannerSrc.indexOf("internal fun WorldQuickTouchBanner(", bannerStart)
        val bannerBody = bannerSrc.substring(bannerStart, bannerEnd)

        assertTrue(
            "CAPTURE_STATUS banner must include an IconButton that clears captureStatus when capture is not in progress",
            listOf(
                "if (!captureInProgress)",
                "IconButton(",
                "onClick = onDismiss",
            ).all { bannerBody.contains(it) },
        )
        assertTrue(
            "CAPTURE_STATUS dismiss IconButton must have at least a 48dp by 48dp touch target",
            bannerBody.contains(".defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)"),
        )
        assertTrue(
            "CAPTURE_STATUS dismiss IconButton must expose world_capture_status_dismiss_button testTag",
            bannerBody.contains(".testTag(\"world_capture_status_dismiss_button\")"),
        )
    }

    @Test
    fun deleteCustomGridSwitchesActiveCacheToAgniBeforeClearingDirectory() {
        val hostSrc = loadPackage("viewer-host", "app.linkpoint.viewer")

        assertTrue(
            "ViewerHost must declare gridCacheMutex = Mutex() to serialize cache transitions",
            hostSrc.contains("internal val gridCacheMutex = Mutex()"),
        )

        val deleteStart = hostSrc.indexOf("internal fun ViewerHost.deleteCustomGridImpl(key: String)")
        assertTrue("ViewerHost must define deleteCustomGridImpl(key: String)", deleteStart >= 0)
        val deleteBody = hostSrc.substring(deleteStart)

        assertTrue(
            "deleteCustomGrid must serialize cache transitions with gridCacheMutex.withLock",
            deleteBody.contains("gridCacheMutex.withLock"),
        )
        for (activeCheck in listOf(
            "removedCacheKey == caches.activeGridKey()",
            "removedCacheKey == activeGridCacheKey.value",
            "removedCacheKey == prefs.activeGridCacheKey",
        )) {
            assertTrue(
                "deleteCustomGrid must check `$activeCheck` before deleting",
                deleteBody.contains(activeCheck),
            )
        }

        val switchIdx = deleteBody.indexOf("switchActiveGridCacheLocked(Grid.AGNI)")
        val clearIdx = deleteBody.indexOf("caches.clearGrid(removedCacheKey)")
        val overviewIdx = deleteBody.indexOf("publishCacheOverview(caches.overview())")
        assertTrue("deleteCustomGrid must switch active cache to Grid.AGNI", switchIdx >= 0)
        assertTrue("deleteCustomGrid must call caches.clearGrid(removedCacheKey)", clearIdx > switchIdx)
        assertTrue("deleteCustomGrid must refresh cacheOverview after clearing", overviewIdx > clearIdx)
    }

    @Test
    fun switchActiveGridCacheSerializesThroughMutexAndResetsGridCaches() {
        val hostSrc = loadPackage("viewer-host", "app.linkpoint.viewer")

        // The mutex stays on the public switchActiveGridCache wrapper; the
        // synchronization body moved to the switchActiveGridCacheLocked
        // extension in ViewerHostCacheTopologyExtensions.kt.
        val wrapperBody = sliceBetween(
            hostSrc,
            "internal suspend fun switchActiveGridCache(",
            "internal fun reloadGridScopedPrefs(",
        )
        assertTrue(
            "switchActiveGridCache must serialize with gridCacheMutex.withLock and delegate to switchActiveGridCacheLocked",
            listOf("gridCacheMutex.withLock", "switchActiveGridCacheLocked(").all { wrapperBody.contains(it) },
        )
        val switchBody = sliceBetween(
            hostSrc,
            "internal suspend fun ViewerHost.switchActiveGridCacheLocked(",
            "internal fun ViewerHost.clearInMemoryAssetCaches(",
        )

        for (requiredSync in listOf(
            "updateLindenSession: Boolean = grid.kind != DestinationKind.LINKPOINT_WORLD",
            "if (updateLindenSession) {\n        session.setActiveGrid(grid)\n    }",
            "clearSessionTransientStateBridge(userInitiated = false, clearTransientUserStores = true)",
            "backgroundCache.resetPendingWrites()",
            "chatTranslationController.resetSessionState()",
            "mcpPolicy.resetSessionState(reason = \"grid_switch\", clearAuditLog = true)",
            "mcpApprovalNotifications.cancelForSessionReset()",
            "clearInMemoryAssetCaches(clearStagedSoundFiles = false)",
            "caches.switchGrid(targetKey)",
            "soundController.switchCacheDirectory(",
            "streamingCache.reconfigure(",
            "prefs.activeGridCacheKey = targetKey",
            "activeGridCacheKey.value = targetKey",
            "activeGridDisplayLabel.value = grid.label",
            "cacheOverview.value = caches.overview()",
        )) {
            assertTrue(
                "switchActiveGridCacheLocked must execute `$requiredSync`",
                switchBody.contains(requiredSync),
            )
        }
    }

    private fun sliceBetween(source: String, startMarker: String, endMarker: String): String {
        val start = source.indexOf(startMarker)
        assertTrue("Expected `$startMarker` in source", start >= 0)
        val end = source.indexOf(endMarker, start)
        assertTrue("Expected `$endMarker` after `$startMarker` in source", end > start)
        return source.substring(start, end)
    }

    @Test
    fun assetCacheClearsInvokeLandmarkAssetCacheClear() {
        val hostSrc = loadPackage("viewer-host", "app.linkpoint.viewer")
        val blocks = listOf(
            "clearInMemoryAssetCaches" to sliceBetween(
                hostSrc,
                "internal fun ViewerHost.clearInMemoryAssetCaches(",
                "internal fun ViewerHost.setCacheLocationExternalImpl(",
            ),
            "clearCacheBucket(CacheBucket.MESHES_ASSETS)" to sliceBetween(
                hostSrc,
                // Anchor on the clearCacheBucket branch body: cacheBucketLabel earlier in
                // ViewerHost also has a "CacheBucket.MESHES_ASSETS ->" label arm, and slicing
                // from that first occurrence never reaches the cache-clearing branch.
                "CacheBucket.MESHES_ASSETS -> {\n                            meshes.clear()",
                "CacheBucket.GLTF_ASSETS ->",
            ),
        )
        for ((label, body) in blocks) {
            assertTrue(
                "$label must invoke session.clearLandmarkAssetCache()",
                body.contains("session.clearLandmarkAssetCache()"),
            )
        }
    }

    @Test
    fun refreshActiveGridIsPrivateAndSelectActiveGridIsPublicCoordinator() {
        // refreshActiveGrid is internal (module-private): its JVM name is
        // mangled, so it cannot be called from outside viewer-host.
        val refreshMethod = ViewerHost::class.java.declaredMethods.first {
            it.name.startsWith("refreshActiveGrid") && it.parameterCount == 0
        }
        assertTrue(
            "ViewerHost.refreshActiveGrid() must stay internal so callers cannot bypass cache synchronization",
            refreshMethod.name.contains('$'),
        )
        val selectMethod = ViewerHost::class.java.getDeclaredMethod(
            "selectActiveGrid",
            String::class.java,
            Boolean::class.javaPrimitiveType,
        )
        assertTrue(
            "ViewerHost.selectActiveGrid() must be public for centralized grid activation",
            java.lang.reflect.Modifier.isPublic(selectMethod.modifiers),
        )
    }
}

@RunWith(RobolectricTestRunner::class)
class SessionTeardownAndWorldLifecycleBehaviorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("session_teardown_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedRetainedChat(host: ViewerHost) {
        val chatFlow = host.session.chat as MutableStateFlow<List<ChatEntry>>
        chatFlow.value = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Alice",
                text = "Retained local message",
                timestampMs = 1_000L,
            ),
        )
    }

    @Test
    fun logoutDelegatesToPerformLogoutImplAndClearsTransientState() {
        val host = createHost("logout_impl")
        try {
            host.loginUi.value = LoginUi.Failed("Stale error")
            host.imTarget.value = UUID.randomUUID() to "Bob"
            host.placesDrawerOpen.value = true
            host.pendingMapRegionQuery.value = "Ahern"
            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = "logout-toast-${UUID.randomUUID()}",
                    kind = NotificationKind.SIMULATOR_ALERT,
                    category = NotificationCategory.ALERTS,
                    title = "Alert",
                    body = "Before logout",
                    timestampMs = 1_000L,
                    status = NotificationStatus.UNREAD,
                ),
            )

            host.logout()

            assertEquals(LoginUi.Idle, host.loginUi.value)
            assertNull("logout must clear imTarget via clearSessionTransientStateImpl", host.imTarget.value)
            assertFalse("logout must close placesDrawerOpen", host.placesDrawerOpen.value)
            assertNull("logout must clear pendingMapRegionQuery", host.pendingMapRegionQuery.value)
            assertTrue(
                "logout must reset notificationPresentation",
                host.notificationPresentation.activeAlertToasts.value.isEmpty(),
            )
            assertTrue(
                "logout must clear outboundChatQueue",
                host.outboundChatQueue.pendingMessages.value.isEmpty(),
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun enterWorldClearsRetainedChatAndTransientStateWithoutTouchingSecondLifeLoginState() {
        val host = createHost("enter_world")
        try {
            val savedProfile = SavedAccountProfile(
                gridKey = Grid.AGNI.key,
                gridLabel = Grid.AGNI.label,
                residentName = "Alice Resident",
            )
            host.prefs.savePasswordEnabled = true
            val _ = host.prefs.upsertSavedAccount(savedProfile)
            val savedBefore = host.prefs.loadSavedAccounts()
            host.loginUi.value = LoginUi.Failed("In-flight SL login error")

            seedRetainedChat(host)
            assertTrue(host.session.chat.value.isNotEmpty())
            host.imTarget.value = UUID.randomUUID() to "Bob"
            host.placesDrawerOpen.value = true
            host.pendingMapRegionQuery.value = "Ahern"

            host.enterWorld(Grid.MY_WORLD, "Explorer")

            assertNotNull("enterWorld must start a LocalWorldSession", host.worldSession.value)
            assertTrue("enterWorld must clear retained chat", host.session.chat.value.isEmpty())
            assertNull("enterWorld must clear transient imTarget", host.imTarget.value)
            assertFalse("enterWorld must clear transient placesDrawerOpen", host.placesDrawerOpen.value)
            assertNull("enterWorld must clear transient pendingMapRegionQuery", host.pendingMapRegionQuery.value)

            // Worlds TPV isolation: enterWorld aborts in-flight SL login to Idle without wiping saved credentials/accounts.
            assertEquals("enterWorld must abort in-flight SL login back to Idle", LoginUi.Idle, host.loginUi.value)
            assertTrue("enterWorld must not alter savePasswordEnabled", host.prefs.savePasswordEnabled)
            assertEquals("enterWorld must not alter savedAccounts", savedBefore, host.prefs.loadSavedAccounts())
        } finally {
            host.leaveWorld()
            host.close()
        }
    }
}
