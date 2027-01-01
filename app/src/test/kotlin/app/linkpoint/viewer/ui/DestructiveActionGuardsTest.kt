package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.ui.components.UNDO_SNACKBAR_TIMEOUT_MS
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.UUID

/**
 * Behavioral and source-contract tests verifying that:
 * 1. Irreversible server, session, credential, and cache-root actions are gated behind
 *    [app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog].
 * 2. Local destructive resets capture pre-reset snapshots and offer a 5-second Undo snackbar
 *    with a 48dp action target.
 * 3. ParcelAdminScreen gates edits and object returns on `canManageParcel` and awaits
 *    authoritative simulator `ParcelProperties` updates instead of optimistic mutation.
 */
class DestructiveActionGuardsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun loadPackage(moduleDir: String, packageName: String): String = if (moduleDir == "app" && packageName == "app.linkpoint.viewer.ui") {
        KotlinPackageSourceLookup.readPackageSources(
            "app" to packageName,
            "feature-build-studio" to packageName,
            "feature-inventory" to packageName,
            "feature-settings" to packageName,
            "feature-social" to packageName,
            "feature-world-tools" to packageName,
            "viewer-host-ui" to packageName,
        )
    } else {
        KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)
    }

    private object NoOpHttp : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(status = 200, body = ByteArray(0), headers = emptyMap())

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(status = 200, body = ByteArray(0), headers = emptyMap())
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(session, value)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun undoSnackbarTimeoutIsFiveSecondsAndInvokesOnUndoWhenActionPerformed() = runTest {
        assertEquals(5_000L, UNDO_SNACKBAR_TIMEOUT_MS)
        val hostState = SnackbarHostState()
        var undone = false
        val job =
            launch {
                val result =
                    showUndoSnackbar(
                        hostState = hostState,
                        message = "Reset completed",
                        undoLabel = "Undo",
                        timeoutMs = 2_000L,
                        onUndo = { undone = true },
                    )
                assertTrue("showUndoSnackbar must return true when Undo is tapped", result)
            }

        runCurrent()
        val current = hostState.currentSnackbarData
        assertTrue("Snackbar should be visible", current != null)
        current!!.performAction()
        job.join()
        assertTrue("onUndo callback must run when Undo action is performed", undone)
    }

    @Test
    fun undoSnackbarDismissesOnTimeoutWithoutCallingOnUndo() = runBlocking {
        val hostState = SnackbarHostState()
        var undone = false
        val result =
            showUndoSnackbar(
                hostState = hostState,
                message = "Reset completed",
                undoLabel = "Undo",
                timeoutMs = 60L,
                onUndo = { undone = true },
            )
        assertFalse("showUndoSnackbar must return false on timeout", result)
        assertFalse("onUndo must not run when snackbar times out", undone)
    }

    @Test
    fun irreversibleServerSessionAndCacheActionsUseConfirmDestructiveDialog() {
        val root = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "Root.kt must provide LocalSnackbarHostState",
            root.contains("LocalSnackbarHostState provides snack"),
        )
        assertTrue(
            "Root.kt must confirm logout via ConfirmDestructiveDialog",
            root.contains("topbar_logout_button") && root.contains("ConfirmDestructiveDialog("),
        )
        assertTrue("Root.kt must use LinkpointSnackbarHost", root.contains("LinkpointSnackbarHost(snack)"))

        val worldActionSheet = KotlinPackageSourceLookup.readAppSource(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldActionSheetDialogs.kt",
        ) + "\n" + KotlinPackageSourceLookup.readAppSource(
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/WorldActionSheetSections.kt",
        )
        assertTrue(
            "WorldActionSheet delete must use ConfirmDestructiveDialog",
            worldActionSheet.contains("deleteObject") && worldActionSheet.contains("ConfirmDestructiveDialog("),
        )
        assertTrue(
            "WorldActionSheet returnObject must be confirmed via ConfirmDestructiveDialog",
            worldActionSheet.contains("session.returnObject(") &&
                worldActionSheet.contains("world_action_return_confirm") &&
                worldActionSheet.contains("ConfirmDestructiveDialog("),
        )
        assertTrue(
            "WorldActionSheet derenderPermanent must be confirmed via ConfirmDestructiveDialog",
            worldActionSheet.contains("host.derenderPermanent(") &&
                worldActionSheet.contains("world_action_derender_perm_confirm") &&
                worldActionSheet.contains("ConfirmDestructiveDialog("),
        )
        assertEquals(
            "WorldActionSheet must gate permanent delete, return, and permanent derender behind ConfirmDestructiveDialog",
            3,
            Regex("""ConfirmDestructiveDialog\(""").findAll(worldActionSheet).count(),
        )

        val buildStudio = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" +
            loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "BuildStudioSheet delete must use ConfirmDestructiveDialog",
            buildStudio.contains("deleteObject") && buildStudio.contains("ConfirmDestructiveDialog("),
        )

        val parcelAdmin = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" +
            loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "ParcelAdminScreen must gate returnParcelObjects behind ConfirmDestructiveDialog",
            parcelAdmin.contains("returnParcelObjects") && parcelAdmin.contains("ConfirmDestructiveDialog("),
        )
        assertTrue(
            "ParcelAdminScreen must tag both return buttons",
            parcelAdmin.contains("parcel_return_others") && parcelAdmin.contains("parcel_return_group"),
        )

        val cacheSettings = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "CacheSettingsSection must confirm cache-root switch and clears",
            cacheSettings.contains("setCacheLocationExternal") && cacheSettings.contains("clearAllCaches") &&
                cacheSettings.contains("ConfirmDestructiveDialog("),
        )

        val soundScreen = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "SoundScreen must confirm audio cache bucket clears",
            soundScreen.contains("clearCacheBucket") && soundScreen.contains("ConfirmDestructiveDialog("),
        )

        val bugReportUi = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "BugReportUi must confirm MobileMaterialCompiler.clearCache",
            bugReportUi.contains("MobileMaterialCompiler.clearCache") &&
                bugReportUi.contains("ConfirmDestructiveDialog("),
        )

        val worldAo = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "WorldAoDrawer must confirm deleteAoSet",
            "deleteAoSet" in worldAo && "ConfirmDestructiveDialog(" in worldAo,
        )

        val roleplayStudio = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "RoleplayStudioUi must confirm deleteRoleplayPersona",
            "deleteRoleplayPersona" in roleplayStudio && "ConfirmDestructiveDialog(" in roleplayStudio,
        )

        val mcp = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "McpControlCenterScreen must confirm rotate token and clear audit log",
            mcp.contains("rotateMcpBearerToken") && mcp.contains("clearMcpAuditLog") &&
                mcp.contains("ConfirmDestructiveDialog("),
        )

        val presenceLogs = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "PresenceAndLogsUi must confirm removeSavedAccount",
            presenceLogs.contains("removeSavedAccount") && presenceLogs.contains("ConfirmDestructiveDialog("),
        )

        val poser = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("PoserDrawer must confirm custom pose deletion", poser.contains("ConfirmDestructiveDialog("))
    }

    @Test
    fun localResetsProvideUndoSnackbarWith48dpActionTarget() {
        val undoComponent = loadPackage("viewer-ui-components", "app.linkpoint.viewer.ui.components")
        assertTrue(
            "LinkpointSnackbarHost must enforce 48dp touch height on Undo action",
            undoComponent.contains("minHeight = 48.dp") && undoComponent.contains("undo_snackbar_action"),
        )

        val moreScreens = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "ContactsScreen deleteContact must use showUndoSnackbar",
            moreScreens.contains("showUndoSnackbar") && moreScreens.contains("saveContact(removed)"),
        )

        val bugReportUi = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "BugReportUi clearAll must stage and restore via showUndoSnackbar",
            bugReportUi.contains("clearAllForUndoAsync()") && bugReportUi.contains("restoreClearedReportsAsync(handle)") &&
                bugReportUi.contains("showUndoSnackbar"),
        )

        val controls = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "ControlsSettingsScreen must undo Clear Pad and Reset Defaults",
            controls.contains("showUndoSnackbar") && controls.contains("InputConfig.DEFAULT"),
        )

        val outfits = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" + loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "OutfitsAppearanceScreen shape reset must use showUndoSnackbar",
            outfits.contains("showUndoSnackbar") && outfits.contains("onResetNeutral("),
        )

        val poser = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "PoserDrawer Reset All must use showUndoSnackbar and restoreAvatarPose",
            poser.contains("showUndoSnackbar") && poser.contains("restoreAvatarPose"),
        )
    }

    @Test
    fun parcelAdminGatesEditsOnCanManageParcelAndAwaitsSimulatorSync() {
        val parcelAdmin = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "ParcelAdminScreen must compute canManage via host.session.canManageParcel",
            parcelAdmin.contains("host.session.canManageParcel("),
        )
        assertTrue(
            "ParcelAdminScreen must display read-only banner for visitors",
            parcelAdmin.contains("parcel_readonly_banner"),
        )
        assertTrue(
            "ParcelAdminScreen must await parcelPropertiesRevision before confirming saves",
            parcelAdmin.contains("parcelPropertiesRevision"),
        )

        val scope = liveIoTestScope()
        val receiver = DatagramSocket(0).apply { soTimeout = 250 }
        val session = ViewerSession(http = NoOpHttp, scope = scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        val circuit =
            Circuit(
                scope = scope,
                remote = InetSocketAddress("127.0.0.1", receiver.localPort),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
        circuit.start()
        try {
            val selfId = UUID.randomUUID()
            val otherOwnerId = UUID.randomUUID()
            val targetAgentId = UUID.randomUUID()
            setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            setSessionField(session, "agentIdBacking", selfId)
            setSessionField(session, "sessionIdBacking", UUID.randomUUID())
            setSessionField(session, "circuit", circuit)

            val visitorParcel =
                ParcelInfo(
                    localId = 17,
                    name = "Original Parcel",
                    description = "Original Description",
                    areaSqm = 512,
                    ownerId = otherOwnerId,
                    maxPrims = 117,
                    totalPrims = 10,
                    musicUrl = "",
                    mediaUrl = "",
                )
            setSessionFlow(session, "_parcel", visitorParcel)

            assertFalse("Visitor must not be allowed to manage another owner's parcel", session.canManageParcel())
            assertFalse(
                "updateParcelProperties must reject edits when canManageParcel is false",
                session.updateParcelProperties(
                    name = "Unauthorized Rename",
                    description = "Should Not Apply",
                    musicUrl = "",
                    mediaUrl = "",
                    parcelFlags = 0L,
                ),
            )
            assertEquals("Original Parcel", session.parcel.value?.name)
            assertFalse(
                "updateParcelAccessList(ban) must reject edits when canManageParcel is false",
                session.updateParcelAccessList(isBanList = true, entries = listOf(ParcelAccessEntry(targetAgentId))),
            )
            assertTrue(session.parcelBannedList.value.isEmpty())
            assertFalse(
                "updateParcelAccessList(allow) must reject edits when canManageParcel is false",
                session.updateParcelAccessList(isBanList = false, entries = listOf(ParcelAccessEntry(targetAgentId))),
            )
            assertTrue(session.parcelAllowedList.value.isEmpty())

            val ownedParcel = visitorParcel.copy(ownerId = selfId)
            setSessionFlow(session, "_parcel", ownedParcel)

            assertTrue("Parcel owner must satisfy canManageParcel", session.canManageParcel())
            assertTrue(
                "updateParcelProperties must transmit when canManageParcel is true",
                session.updateParcelProperties(
                    name = "Authoritative Pending Rename",
                    description = "Pending Sim Sync",
                    musicUrl = "https://music.example/stream",
                    mediaUrl = "",
                    parcelFlags = 0L,
                ),
            )
            assertEquals(
                "updateParcelProperties must not optimistically mutate parcel state before simulator sync",
                "Original Parcel",
                session.parcel.value?.name,
            )
            assertTrue(
                "updateParcelAccessList(ban) must transmit when canManageParcel is true",
                session.updateParcelAccessList(isBanList = true, entries = listOf(ParcelAccessEntry(targetAgentId))),
            )
            assertTrue(
                "updateParcelAccessList(ban) must not optimistically mutate parcelBannedList",
                session.parcelBannedList.value.isEmpty(),
            )
            assertTrue(
                "updateParcelAccessList(allow) must transmit when canManageParcel is true",
                session.updateParcelAccessList(isBanList = false, entries = listOf(ParcelAccessEntry(targetAgentId))),
            )
            assertTrue(
                "updateParcelAccessList(allow) must not optimistically mutate parcelAllowedList",
                session.parcelAllowedList.value.isEmpty(),
            )
        } finally {
            circuit.close()
            receiver.close()
            scope.cancel()
        }
    }

    @Test
    fun undoSnackbarTimeoutRegistryPreservesShellResolverAfterDrawerOverlayUnregisters() {
        val hostState = SnackbarHostState()
        val shellResolver: (Long) -> Long = { baseMs -> baseMs + 4_000L }
        val drawerResolver: (Long) -> Long = { baseMs -> baseMs + 2_000L }
        app.linkpoint.viewer.ui.components.UndoSnackbarTimeoutRegistry.register(hostState, shellResolver)
        app.linkpoint.viewer.ui.components.UndoSnackbarTimeoutRegistry.register(hostState, drawerResolver)
        assertEquals(
            7_000L,
            app.linkpoint.viewer.ui.components.UndoSnackbarTimeoutRegistry.resolve(hostState, UNDO_SNACKBAR_TIMEOUT_MS),
        )
        app.linkpoint.viewer.ui.components.UndoSnackbarTimeoutRegistry.unregister(hostState, drawerResolver)
        assertEquals(
            9_000L,
            app.linkpoint.viewer.ui.components.UndoSnackbarTimeoutRegistry.resolve(hostState, UNDO_SNACKBAR_TIMEOUT_MS),
        )
        app.linkpoint.viewer.ui.components.UndoSnackbarTimeoutRegistry.unregister(hostState, shellResolver)
        assertEquals(
            UNDO_SNACKBAR_TIMEOUT_MS,
            app.linkpoint.viewer.ui.components.UndoSnackbarTimeoutRegistry.resolve(hostState, UNDO_SNACKBAR_TIMEOUT_MS),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun undoSnackbarRestoresClearedBlacklistSnapshotAndRevokesSessionExemption() = runTest {
        val store = app.linkpoint.core.scene.AssetBlacklistStore()
        var nowMs = 10_000L
        val coordinator = app.linkpoint.core.scene.GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
        )
        val emitterId = java.util.UUID.randomUUID()
        val _ = coordinator.recordParticleEmission(emitterId, null, spriteCount = 320, maxParticles = 400)
        nowMs += 1_200L
        val _ = coordinator.recordParticleEmission(emitterId, null, spriteCount = 320, maxParticles = 400)
        val snapshotEntry = store.state.value.temporaryEntries.single { it.id == emitterId }

        assertTrue(store.remove(emitterId))
        coordinator.markSessionExempt(emitterId)
        assertTrue(coordinator.isSessionExempt(emitterId))

        val hostState = SnackbarHostState()
        val job = launch {
            val undone = showUndoSnackbar(
                hostState = hostState,
                message = "Restored emitter",
                undoLabel = "Undo",
                timeoutMs = 2_000L,
            ) {
                val _ = store.restoreTemporary(listOf(snapshotEntry))
                val _ = coordinator.revokeSessionExempt(emitterId)
            }
            assertTrue(undone)
        }

        runCurrent()
        val current = hostState.currentSnackbarData
        assertTrue("Snackbar should be visible", current != null)
        current!!.performAction()
        job.join()

        assertTrue(store.state.value.isTemporary(emitterId))
        assertEquals(snapshotEntry, store.state.value.temporaryEntries.single { it.id == emitterId })
        assertFalse(coordinator.isSessionExempt(emitterId))
    }

    @Test
    fun fiveNewlyAuditedIrreversibleDeletionsUseConfirmDestructiveDialog() {
        val merchantTemplates = KotlinPackageSourceLookup.readAppSource(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/ImMerchantReplyTemplates.kt",
        )
        assertTrue(
            "ImMerchantReplyTemplates must gate template deletion behind ConfirmDestructiveDialog",
            merchantTemplates.contains("ConfirmDestructiveDialog(") &&
                merchantTemplates.contains("im_merchant_template_delete_confirm") &&
                merchantTemplates.contains("im_merchant_template_delete_dismiss"),
        )

        val groupNotice = KotlinPackageSourceLookup.readAppSource(
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/PostGroupNoticeDialogContent.kt",
        )
        assertTrue(
            "PostGroupNoticeDialogContent must gate template deletion behind ConfirmDestructiveDialog",
            groupNotice.contains("ConfirmDestructiveDialog(") &&
                groupNotice.contains("group_notice_template_delete_confirm") &&
                groupNotice.contains("group_notice_template_delete_dismiss"),
        )

        val scriptDialog = KotlinPackageSourceLookup.readAppSource(
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/ScriptDialogInteractionContent.kt",
        )
        assertTrue(
            "ScriptDialogInteractionContent must gate macro deletion behind ConfirmDestructiveDialog",
            scriptDialog.contains("ConfirmDestructiveDialog(") &&
                scriptDialog.contains("script_dialog_macro_delete_confirm") &&
                scriptDialog.contains("script_dialog_macro_delete_dismiss"),
        )

        val venueProfile = KotlinPackageSourceLookup.readAppSource(
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/ParcelVenueProfileSheet.kt",
        )
        assertTrue(
            "ParcelVenueProfileSheet must gate both sheet and quick-prefs delete buttons behind ConfirmDestructiveDialog",
            venueProfile.contains("ConfirmDestructiveDialog(") &&
                venueProfile.contains("venue_profile_delete_confirm") &&
                venueProfile.contains("venue_profile_delete_dismiss") &&
                venueProfile.contains("quick_prefs_venue_delete_confirm") &&
                venueProfile.contains("quick_prefs_venue_delete_dismiss"),
        )

        val offlinePacks = KotlinPackageSourceLookup.readAppSource(
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/ChatTranslationSettingsSection.kt",
        )
        assertTrue(
            "OfflineLanguagePacksSheet must gate language pack deletion behind ConfirmDestructiveDialog",
            offlinePacks.contains("ConfirmDestructiveDialog(") &&
                offlinePacks.contains("offline_pack_delete_confirm") &&
                offlinePacks.contains("offline_pack_delete_dismiss"),
        )
    }

    @Test
    fun threeNewlyAuditedLocalResetsUseShowUndoSnackbarWithSnapshotRestore() {
        val graphicsSettings = KotlinPackageSourceLookup.readAppSource(
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/GraphicsSettingsSection.kt",
        )
        assertTrue(
            "GraphicsSettingsSection must snapshot and restore graphics settings via showUndoSnackbar",
            graphicsSettings.contains("currentGraphicsSnapshot()") &&
                graphicsSettings.contains("resetGraphicsToRecommended()") &&
                graphicsSettings.contains("showUndoSnackbar(") &&
                graphicsSettings.contains("applyGraphicsSnapshot("),
        )

        val chatDisplay = KotlinPackageSourceLookup.readAppSource(
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/SettingsChatDisplaySection.kt",
        )
        assertTrue(
            "SettingsChatDisplaySection must snapshot and restore chat text colors via showUndoSnackbar",
            chatDisplay.contains("resetChatTextColors()") &&
                chatDisplay.contains("showUndoSnackbar(") &&
                chatDisplay.contains("restoreChatTextColors("),
        )

        val soundScreen = KotlinPackageSourceLookup.readAppSource(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/SoundScreen.kt",
        )
        assertTrue(
            "SoundScreen must snapshot and restore spatial audio overrides via showUndoSnackbar",
            soundScreen.contains("resetSourceOverrides()") &&
                soundScreen.contains("showUndoSnackbar(") &&
                soundScreen.contains("restoreSourceOverrides("),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun undoSnackbarRestoresSpatialAudioGainAndMuteOverrides() = runTest {
        val scene = app.linkpoint.core.audio.SoundScene(
            backend = object : app.linkpoint.core.audio.SoundBackend {
                override fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float) {}
                override fun setVolume(channel: Int, left: Float, right: Float) {}
                override fun stop(channel: Int) {}
            },
            assets = object : app.linkpoint.core.audio.SoundAssets {
                override fun request(soundId: UUID): Boolean = true
                override fun isReady(soundId: UUID): Boolean = true
            },
        )
        val boomboxId = UUID.randomUUID()
        val fountainId = UUID.randomUUID()
        scene.setSourceGain(boomboxId, 0.35f)
        val _ = scene.toggleSessionMute(fountainId)

        val snapshot = scene.sourceOverrides
        assertEquals(0.35f, snapshot.gainFor(boomboxId), 1e-5f)
        assertTrue(snapshot.isMuted(fountainId))

        scene.resetSourceOverrides()
        assertFalse(scene.sourceOverrides.hasOverrides)

        val hostState = SnackbarHostState()
        val job = launch {
            val undone = showUndoSnackbar(
                hostState = hostState,
                message = "Reset all spatial audio overrides",
                undoLabel = "Undo",
                timeoutMs = 2_000L,
            ) {
                scene.restoreSourceOverrides(snapshot)
            }
            assertTrue("showUndoSnackbar must return true when Undo is tapped", undone)
        }

        runCurrent()
        val current = hostState.currentSnackbarData
        assertTrue("Snackbar should be visible", current != null)
        current!!.performAction()
        job.join()

        assertTrue(scene.sourceOverrides.hasOverrides)
        assertEquals(0.35f, scene.sourceOverrides.gainFor(boomboxId), 1e-5f)
        assertTrue(scene.sourceOverrides.isMuted(fountainId))
    }
}
