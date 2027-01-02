package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.ParcelExperiencesState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class ParcelAdminDraftAndFeedbackRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotionForIdle() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    private val ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
        composeRule.mainClock.autoAdvance = true
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        app.host.session.rlva.clearAll()
        app.host.setRlvaEnabled(false)
        app.host.session.clearParcelObjectHighlight()
        setParcelExperiences(app.host.session, ParcelExperiencesState())
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    private fun sampleParcel(
        localId: Int = 14,
        name: String = "Harbor Lot",
        description: String = "Waterfront parcel",
        owner: UUID? = ownerId,
        otherCleanTime: Int = 15,
    ): ParcelInfo = ParcelInfo(
        localId = localId,
        name = name,
        description = description,
        areaSqm = 1024,
        ownerId = owner,
        maxPrims = 351,
        totalPrims = 12,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = ParcelFlags.ALLOW_FLY,
        otherCleanTime = otherCleanTime,
    )

    @Suppress("UNCHECKED_CAST")
    private fun configureSession(
        session: ViewerSession,
        state: ConnectionState,
        selfId: UUID = ownerId,
        parcel: ParcelInfo? = null,
        agentPosition: Vec3 = Vec3(66f, 98f, 25f),
        sessionId: UUID = UUID.randomUUID(),
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = state

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, sessionId)

        val parcelField = ViewerSession::class.java.getDeclaredField("_parcel")
        parcelField.isAccessible = true
        (parcelField.get(session) as MutableStateFlow<ParcelInfo?>).value = parcel

        val posField = ViewerSession::class.java.getDeclaredField("_agentPosition")
        posField.isAccessible = true
        (posField.get(session) as MutableStateFlow<Vec3>).value = agentPosition

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = if (state == ConnectionState.CONNECTED) {
            Circuit(
                scope = testScope,
                remote = InetSocketAddress("127.0.0.1", 9002),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
        } else {
            null
        }
        circuitField.set(session, activeCircuit)
    }

    @Suppress("UNCHECKED_CAST")
    private fun emitParcel(
        session: ViewerSession,
        parcel: ParcelInfo?,
    ) {
        val parcelField = ViewerSession::class.java.getDeclaredField("_parcel")
        parcelField.isAccessible = true
        (parcelField.get(session) as MutableStateFlow<ParcelInfo?>).value = parcel
    }

    @Suppress("UNCHECKED_CAST")
    private fun setRegion(
        session: ViewerSession,
        region: RegionInfo?,
    ) {
        val regionField = ViewerSession::class.java.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(session) as MutableStateFlow<RegionInfo?>).value = region
    }

    @Suppress("UNCHECKED_CAST")
    private fun setParcelExperiences(
        session: ViewerSession,
        state: ParcelExperiencesState,
    ) {
        val expField = ViewerSession::class.java.getDeclaredField("_parcelExperiences")
        expField.isAccessible = true
        (expField.get(session) as MutableStateFlow<ParcelExperiencesState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun bumpParcelRevision(session: ViewerSession) {
        val revField = ViewerSession::class.java.getDeclaredField("_parcelPropertiesRevision")
        revField.isAccessible = true
        val revFlow = revField.get(session) as MutableStateFlow<Long>
        revFlow.value = revFlow.value + 1L
    }

    @Suppress("UNCHECKED_CAST")
    private fun emitSimulatorAlert(
        session: ViewerSession,
        message: String,
    ) {
        val notifField = ViewerSession::class.java.getDeclaredField("_liveNotifications")
        notifField.isAccessible = true
        val notifFlow = notifField.get(session) as MutableSharedFlow<NotificationRecord>
        val _ = notifFlow.tryEmit(
            NotificationRecord(
                id = "alert:test:${System.nanoTime()}",
                category = NotificationCategory.ALERTS,
                kind = NotificationKind.SIMULATOR_ALERT,
                title = "Simulator Alert",
                subtitle = "",
                body = message,
                timestampMs = System.currentTimeMillis(),
                status = NotificationStatus.UNREAD,
                modal = false,
            ),
        )
    }

    @Test
    fun editingNameRetainsDraftAcrossServerUpdateAndConflictBannerSupportsKeepAndReload() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val initial = sampleParcel(name = "Harbor Lot")
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = initial)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }

        // Edit parcel name locally
        val nameInput = composeRule.onNodeWithTag("parcel_name_input")
        nameInput.performScrollTo().performTextClearance()
        nameInput.performTextInput("My Unsaved Name")
        composeRule.waitForIdle()
        val _ = nameInput.assertTextContains("My Unsaved Name")

        // Server pushes a conflicting update to the same parcel
        emitParcel(app.host.session, initial.copy(name = "Server Override Name"))
        composeRule.waitForIdle()

        // Local edit is retained and conflict banner is displayed with >= 48dp buttons
        val _ = nameInput.assertTextContains("My Unsaved Name")
        val _ = composeRule.onNodeWithTag("parcel_draft_conflict_banner").assertIsDisplayed()
        val keepBounds = composeRule.onNodeWithTag("parcel_draft_keep_local").getUnclippedBoundsInRoot()
        val reloadBounds = composeRule.onNodeWithTag("parcel_draft_reload_server").getUnclippedBoundsInRoot()
        assertTrue("Keep local edits button must be >= 48dp", keepBounds.height >= 48.dp)
        assertTrue("Reload server values button must be >= 48dp", reloadBounds.height >= 48.dp)

        // Tap Keep local edits: banner disappears, local text remains
        val _ = composeRule.onNodeWithTag("parcel_draft_keep_local").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_draft_conflict_banner").assertDoesNotExist()
        val _ = nameInput.assertTextContains("My Unsaved Name")

        // Another server update re-triggers the conflict banner
        emitParcel(app.host.session, initial.copy(name = "Latest Server Name"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_draft_conflict_banner").assertIsDisplayed()

        // Tap Reload server values: banner disappears and input syncs to server value
        val _ = composeRule.onNodeWithTag("parcel_draft_reload_server").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_draft_conflict_banner").assertDoesNotExist()
        val _ = nameInput.assertTextContains("Latest Server Name")
    }

    @Test
    fun editingAutoReturnRetainsDraftAndShowsInlineProgressUntilConfirmed() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val initial = sampleParcel(otherCleanTime = 15)
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = initial)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }

        // Switch to Objects tab
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "objects")
        composeRule.waitForIdle()

        val autoReturnInput = composeRule.onNodeWithTag("parcel_auto_return_input")
        autoReturnInput.performScrollTo().performTextClearance()
        autoReturnInput.performTextInput("45")
        composeRule.waitForIdle()

        // Incoming ParcelInfo update with different otherCleanTime must not overwrite dirty input
        emitParcel(app.host.session, initial.copy(otherCleanTime = 20))
        composeRule.waitForIdle()
        val _ = autoReturnInput.assertTextContains("45")
        val _ = composeRule.onNodeWithTag("parcel_draft_conflict_banner").assertIsDisplayed()

        // Apply auto-return shows inline progress while confirmation is pending
        val _ = composeRule.onNodeWithTag("parcel_auto_return_apply").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_auto_return_apply_progress", useUnmergedTree = true).assertIsDisplayed()

        // Confirm from simulator
        emitParcel(app.host.session, initial.copy(otherCleanTime = 45))
        bumpParcelRevision(app.host.session)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            runCatching {
                composeRule.onNodeWithTag("parcel_auto_return_apply_progress", useUnmergedTree = true).assertDoesNotExist()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
    }

    @Test
    fun crossingToAnotherParcelWhileDirtySurfacesSwitchBannerWithDiscardAndKeepActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcelA = sampleParcel(localId = 10, name = "Parcel Alpha")
        val parcelB = sampleParcel(localId = 20, name = "Parcel Beta")
        val parcelC = sampleParcel(localId = 30, name = "Parcel Gamma")
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = parcelA)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }

        val nameInput = composeRule.onNodeWithTag("parcel_name_input")
        nameInput.performScrollTo().performTextClearance()
        nameInput.performTextInput("Edited Alpha")
        composeRule.waitForIdle()

        // Avatar crosses onto parcelB while dirty
        emitParcel(app.host.session, parcelB)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_draft_switch_banner").assertIsDisplayed()
        val discardBounds = composeRule.onNodeWithTag("parcel_draft_discard_switch").getUnclippedBoundsInRoot()
        val keepBounds = composeRule.onNodeWithTag("parcel_draft_keep_editing").getUnclippedBoundsInRoot()
        assertTrue("Discard & load new parcel button must be >= 48dp", discardBounds.height >= 48.dp)
        assertTrue("Keep editing button must be >= 48dp", keepBounds.height >= 48.dp)

        // Keep editing dismisses switch banner and retains local edits
        val _ = composeRule.onNodeWithTag("parcel_draft_keep_editing").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_draft_switch_banner").assertDoesNotExist()
        val _ = nameInput.assertTextContains("Edited Alpha")

        // Crossing to parcelC surfaces banner again, and Discard loads parcelC
        emitParcel(app.host.session, parcelC)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_draft_switch_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_draft_discard_switch").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_draft_switch_banner").assertDoesNotExist()
        val _ = nameInput.assertTextContains("Parcel Gamma")
    }

    @Test
    fun nullParcelRendersLoadingStateReconnectingBannerAndRetryAction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(app.host.session, ConnectionState.DISCONNECTED, parcel = null)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }

        val _ = composeRule.onNodeWithTag("parcel_admin_loading_state").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_admin_reconnecting_banner").assertIsDisplayed()
        val retryBtn = composeRule.onNodeWithTag("parcel_admin_retry_btn")
        val _ = retryBtn.assertIsDisplayed().assertIsNotEnabled()
        val retryBounds = retryBtn.getUnclippedBoundsInRoot()
        assertTrue("Retry button must be >= 48dp", retryBounds.height >= 48.dp)

        // Reconnect and click Retry: triggers requestParcelProperties cleanly
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = null)
        composeRule.waitForIdle()
        val _ = retryBtn.assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_admin_loading_state").assertIsDisplayed()
        // When connected with a circuit, requestParcelProperties succeeds without error banner
        composeRule.onNodeWithTag("parcel_admin_status_banner").assertDoesNotExist()
    }

    @Test
    fun nullParcelLoadingRetryButtonScrollsClearOfFloatingBottomDockInPolishedGlassShell() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(app.host.session, ConnectionState.DISCONNECTED, parcel = null)
        val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }
        val viewportWidth = 360.dp
        val viewportHeight = 560.dp

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = ShellChromeState(
                            title = "Parcel",
                            subtitle = "Ahern · 128,128",
                            balance = "L$1,250",
                            isWide = false,
                            viewportWidthDp = viewportWidth,
                            snack = snack,
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.MORE,
                            onSelectDestination = {},
                            layout = LocalLinkpointLayout.current,
                            look = LocalLinkpointLook.current,
                            packGeometry = LpLayoutModel.geometryFor(polishedPack.key),
                        ),
                    ) {
                        ParcelAdminScreen(host = app.host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val loadingColumn = composeRule.onNodeWithTag("parcel_admin_loading_state")
        val _ = loadingColumn.assertIsDisplayed()
        val retryBtn = composeRule.onNodeWithTag("parcel_admin_retry_btn")
        val _ = retryBtn.performScrollTo()
        // Scroll the container to its bottom edge so the dock overlay padding below the Retry button
        // lifts the button clear of the floating bottom dock.
        val _ = loadingColumn.performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy ->
            val _ = scrollBy(0f, 10_000f)
        }
        composeRule.waitForIdle()
        val _ = retryBtn.assertIsDisplayed()
        val retryBounds = retryBtn.getUnclippedBoundsInRoot()

        assertTrue(
            "Parcel loading Retry button bottom (${retryBounds.bottom}) must clear floating dock top (${dockBounds.top})",
            retryBounds.bottom <= dockBounds.top,
        )
    }

    @Test
    fun saveGeneralShowsInlineProgressAndClearsOnSimulatorConfirmation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val initial = sampleParcel(name = "Old Harbor")
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = initial)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }

        val nameInput = composeRule.onNodeWithTag("parcel_name_input")
        nameInput.performScrollTo().performTextClearance()
        nameInput.performTextInput("Confirmed Harbor")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_save_general").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Inline progress indicator is displayed on Save while waiting for confirmation
        val _ = composeRule.onNodeWithTag("parcel_save_general").performScrollTo()
        val _ = composeRule.onNodeWithTag("parcel_save_general_progress", useUnmergedTree = true).assertIsDisplayed()

        // Simulator confirms update
        emitParcel(app.host.session, initial.copy(name = "Confirmed Harbor"))
        bumpParcelRevision(app.host.session)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            runCatching {
                composeRule.onNodeWithTag("parcel_save_general_progress", useUnmergedTree = true).assertDoesNotExist()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            app.getString(FeatureWorldToolsR.string.settings_parcel_admin_saved_confirmed),
            substring = true,
        ).assertIsDisplayed()
    }

    @Test
    fun subdivideAndJoinButtonsShowInlineProgressWhileOperationIsInFlight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcel = sampleParcel(owner = ownerId)
        val presetBounds = ParcelSelectionBounds(16f, 16f, 48f, 48f)
        val feedbackEvents = mutableListOf<AsyncActionFeedback>()
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = parcel)

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ParcelBoundsSelectorSection(
                    host = app.host,
                    parcel = parcel,
                    onFeedback = { feedbackEvents.add(it) },
                    initialSelection = presetBounds,
                )
            }
        }

        // Start Subdivide and verify inline progress indicator while waiting for confirmation
        val _ = composeRule.onNodeWithTag("parcel_subdivide_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_confirm_subdivide").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_subdivide_progress", useUnmergedTree = true).assertIsDisplayed()

        // Reject via simulator alert and verify progress clears and Error feedback is emitted
        val rejectMsg = "Cannot subdivide this parcel."
        emitSimulatorAlert(app.host.session, rejectMsg)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            feedbackEvents.any { it is AsyncActionFeedback.Error && it.message == rejectMsg }
        }
        composeRule.onNodeWithTag("parcel_subdivide_progress", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun joinButtonShowsInlineProgressWhileJoinIsInFlight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcel = sampleParcel(owner = ownerId)
        val presetBounds = ParcelSelectionBounds(0f, 0f, 64f, 64f)
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = parcel)

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ParcelBoundsSelectorSection(
                    host = app.host,
                    parcel = parcel,
                    onFeedback = {},
                    initialSelection = presetBounds,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("parcel_join_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_confirm_join").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_join_progress", useUnmergedTree = true).assertIsDisplayed()

        bumpParcelRevision(app.host.session)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            runCatching {
                composeRule.onNodeWithTag("parcel_join_progress", useUnmergedTree = true).assertDoesNotExist()
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun unauthorizedParcelAndEstateErrorsRenderInInlineStatusBannerWithDismiss() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val otherParcel = sampleParcel(owner = otherId)
        configureSession(app.host.session, ConnectionState.CONNECTED, selfId = ownerId, parcel = otherParcel)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }

        // General tab hides the read-only banner for visitors so summary cards take priority
        composeRule.onNodeWithTag("parcel_readonly_banner").assertDoesNotExist()

        // Admin tabs still display the read-only authorization banner for non-owners
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "permissions")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_readonly_banner").assertIsDisplayed()

        // Switch to Estate tab and trigger an estate action to verify LinkpointInlineStatusBanner rendering
        configureSession(app.host.session, ConnectionState.CONNECTED, selfId = ownerId, parcel = sampleParcel(owner = ownerId))
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "estate")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("estate_refresh_covenant_btn").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Requested estate covenant.", substring = true).assertIsDisplayed()

        // Dismiss clears the inline status banner
        val dismissLabel = app.getString(FeatureInventoryR.string.social_info_dismiss)
        val _ = composeRule.onNodeWithText(dismissLabel).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_admin_status_banner").assertDoesNotExist()
    }

    @Test
    fun saveTimeoutRendersErrorBannerWithRetryAndDismiss() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val initial = sampleParcel(name = "Quiet Cove")
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = initial)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }

        val nameInput = composeRule.onNodeWithTag("parcel_name_input")
        nameInput.performScrollTo().performTextClearance()
        nameInput.performTextInput("Timeout Test")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_save_general").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Wait for the 5s simulator confirmation timeout
        composeRule.waitUntil(timeoutMillis = 7_000L) {
            runCatching {
                composeRule.onNodeWithText(
                    app.getString(FeatureWorldToolsR.string.settings_parcel_admin_save_timeout),
                    substring = true,
                ).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.action_retry)).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(FeatureInventoryR.string.social_info_dismiss)).assertIsDisplayed()
    }

    @Test
    fun savingAfterKeepEditingOnSwitchedParcelIsBlockedForPropertiesAndAutoReturn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcelA = sampleParcel(localId = 10, name = "Parcel Alpha", otherCleanTime = 15)
        val parcelB = sampleParcel(localId = 20, name = "Parcel Beta", otherCleanTime = 15)
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = parcelA)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }

        val nameInput = composeRule.onNodeWithTag("parcel_name_input")
        nameInput.performScrollTo().performTextClearance()
        nameInput.performTextInput("Unsaved Alpha")
        composeRule.waitForIdle()

        // Cross onto parcelB and choose Keep editing
        emitParcel(app.host.session, parcelB)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_draft_keep_editing").performClick()
        composeRule.waitForIdle()

        // Saving general properties must be blocked so parcelB is never overwritten
        val switchedNotice = app.getString(FeatureWorldToolsR.string.settings_parcel_admin_parcel_switched_notice, "Parcel Beta")
        val _ = composeRule.onNodeWithTag("parcel_save_general").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_save_general_progress", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(switchedNotice, substring = true).assertIsDisplayed()

        // Applying auto-return must also be blocked on the switched parcel
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "objects")
        composeRule.waitForIdle()
        val autoReturnInput = composeRule.onNodeWithTag("parcel_auto_return_input")
        autoReturnInput.performScrollTo().performTextClearance()
        autoReturnInput.performTextInput("45")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_auto_return_apply").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_auto_return_apply_progress", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
    }

    @Test
    fun savingAndRetryingWhileDisconnectedEmitsReconnectingErrorWithoutThrowing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val initial = sampleParcel(localId = 14, name = "Harbor Lot", otherCleanTime = 15)
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = initial)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }

        val nameInput = composeRule.onNodeWithTag("parcel_name_input")
        nameInput.performScrollTo().performTextClearance()
        nameInput.performTextInput("Offline Edit")
        composeRule.waitForIdle()

        // Drop connection while keeping the parcel loaded
        configureSession(app.host.session, ConnectionState.RECONNECTING, parcel = initial)
        composeRule.waitForIdle()

        val disconnectedText = app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)

        // Saving general properties while reconnecting emits Error instead of throwing
        val _ = composeRule.onNodeWithTag("parcel_save_general").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_save_general_progress", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(disconnectedText, substring = true).assertIsDisplayed()

        // Clicking Retry while still reconnecting also emits Error without throwing
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.action_retry)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_save_general_progress", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithText(disconnectedText, substring = true).assertIsDisplayed()

        // Applying auto-return while reconnecting also emits Error without throwing
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "objects")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_auto_return_apply").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_auto_return_apply_progress", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithText(disconnectedText, substring = true).assertIsDisplayed()
    }

    @Test
    fun computeRemainingPrimsClampsOverCapacityToZeroAndReturnsNullWhenUnknown() {
        assertEquals(339, computeRemainingPrims(totalPrims = 12, maxPrims = 351))
        assertEquals(0, computeRemainingPrims(totalPrims = 351, maxPrims = 351))
        assertEquals(0, computeRemainingPrims(totalPrims = 420, maxPrims = 351))
        assertNull(computeRemainingPrims(totalPrims = null, maxPrims = 351))
        assertNull(computeRemainingPrims(totalPrims = 12, maxPrims = null))
    }

    @Test
    fun maturityBadgeShowsKnownRatingsAndHidesWhenAccessIsUnknownOrNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = sampleParcel())
        setRegion(app.host.session, RegionInfo(name = "Ahern", access = 13, handle = 1099511628032000L))

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_maturity_badge").assertIsDisplayed().assertTextContains("General")

        setRegion(app.host.session, RegionInfo(name = "Ahern", access = 21, handle = 1099511628032000L))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_maturity_badge").assertIsDisplayed().assertTextContains("Moderate")

        setRegion(app.host.session, RegionInfo(name = "Ahern", access = 42, handle = 1099511628032000L))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_maturity_badge").assertIsDisplayed().assertTextContains("Adult")

        setRegion(app.host.session, RegionInfo(name = "Ahern", access = 99, handle = 1099511628032000L))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_maturity_badge").assertDoesNotExist()

        setRegion(app.host.session, RegionInfo(name = "Ahern", access = null, handle = 1099511628032000L))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_maturity_badge").assertDoesNotExist()
    }

    @Test
    fun heroQuickActionsWireTeleportLandmarkAboutRegionAndDisableWhenDisconnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcel = sampleParcel().copy(userLocation = Vec3(110f, 140f, 28f))
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = parcel)
        setRegion(app.host.session, RegionInfo(name = "Ahern", access = 13, handle = 1099511628032000L))

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_hero_actions_row").assertIsDisplayed()
        val teleportBtn = composeRule.onNodeWithTag("parcel_action_teleport_here")
        val landmarkBtn = composeRule.onNodeWithTag("parcel_action_create_landmark")
        val aboutRegionBtn = composeRule.onNodeWithTag("parcel_action_about_region")

        val _ = teleportBtn.assertIsEnabled()
        val _ = landmarkBtn.assertIsEnabled()
        val _ = aboutRegionBtn.assertIsEnabled()
        assertTrue(teleportBtn.getUnclippedBoundsInRoot().height >= 48.dp)
        assertTrue(landmarkBtn.getUnclippedBoundsInRoot().height >= 48.dp)
        assertTrue(aboutRegionBtn.getUnclippedBoundsInRoot().height >= 48.dp)

        // Teleport Here succeeds and shows inline feedback
        val _ = teleportBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(FeatureWorldToolsR.string.parcel_action_teleport_started), substring = true)
            .assertIsDisplayed()

        // Fallback to agent position when userLocation is Vec3.ZERO
        emitParcel(app.host.session, parcel.copy(userLocation = Vec3.ZERO))
        composeRule.waitForIdle()
        val _ = teleportBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(app.getString(FeatureWorldToolsR.string.parcel_action_teleport_started), substring = true)
            .assertIsDisplayed()

        // Landmark invokes createLandmarkHere and updates inline feedback
        val _ = landmarkBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()

        // About Region switches the parcel screen sub-view to "estate"
        val _ = aboutRegionBtn.performClick()
        composeRule.waitForIdle()
        assertEquals("estate", app.host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_PARCEL])

        // Disconnected session disables Teleport Here and Landmark while keeping About Region enabled
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        configureSession(app.host.session, ConnectionState.RECONNECTING, parcel = parcel)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_action_teleport_here").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_action_create_landmark").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_action_about_region").assertIsEnabled()
    }

    @Test
    fun primUsageCardShowsRemainingPrimsAndOwnershipBreakdownWithDashForNulls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val populated = sampleParcel().copy(
            maxPrims = 351,
            totalPrims = 215,
            ownerPrims = 120,
            groupPrims = 64,
            otherPrims = 23,
            tempPrims = 8,
        )
        configureSession(app.host.session, ConnectionState.CONNECTED, parcel = populated)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("parcel_prim_remaining").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_prim_capacity_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_prim_remaining")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("136", substring = true)
        val _ = composeRule.onNodeWithTag("parcel_prim_breakdown_grid").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_prim_breakdown_owner").assertTextContains("120")
        val _ = composeRule.onNodeWithTag("parcel_prim_breakdown_group").assertTextContains("64")
        val _ = composeRule.onNodeWithTag("parcel_prim_breakdown_others").assertTextContains("23")
        val _ = composeRule.onNodeWithTag("parcel_prim_breakdown_temp").assertTextContains("8")

        // Over-capacity parcel clamps remaining to 0 and renders "—" when TempPrims is omitted
        emitParcel(
            app.host.session,
            populated.copy(
                maxPrims = 200,
                totalPrims = 240,
                tempPrims = null,
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_prim_remaining")
            .performScrollTo()
            .assertTextContains("0", substring = true)
        val _ = composeRule.onNodeWithTag("parcel_prim_breakdown_temp").assertTextContains("—")
    }

    @Test
    fun terraformUndoButtonRespectsPermissionsDispatchesUndoLandAndShowsFeedback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcel = sampleParcel(owner = ownerId)
        val expectedSessionId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        configureSession(
            app.host.session,
            ConnectionState.CONNECTED,
            selfId = ownerId,
            parcel = parcel,
            sessionId = expectedSessionId,
        )

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }
        composeRule.waitForIdle()

        // Switch to Terraform tab and Terraform Brush mode
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "terraform")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_land_mode_terraform")
            .performScrollTo()
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_terraform_undo").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_terraform_brush_accordion")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("parcel_terraform_undo").fetchSemanticsNodes().isNotEmpty()
        }
        val undoBtn = composeRule.onNodeWithTag("parcel_terraform_undo")
        val _ = undoBtn.performScrollTo().assertIsDisplayed().assertIsEnabled()
        assertTrue("Undo terrain button must be >= 48dp", undoBtn.getUnclippedBoundsInRoot().height >= 48.dp)

        // Click Undo: sends UndoLand (Low 77) with AgentID + SessionID and shows inline confirmation banner
        val _ = undoBtn.performClick()
        composeRule.waitForIdle()

        val pendingField = Circuit::class.java.getDeclaredField("pending")
        pendingField.isAccessible = true
        val pendingMap = pendingField.get(activeCircuit!!) as Map<*, *>
        val undoPackets = pendingMap.values.mapNotNull { entry ->
            val bytesField = entry!!.javaClass.getDeclaredField("bytes")
            bytesField.isAccessible = true
            PacketCodec.decode(bytesField.get(entry) as ByteArray)
        }.filter { it.messageId == Msg.UndoLand }
        assertEquals("Expected one UndoLand UDP packet to be dispatched", 1, undoPackets.size)
        assertTrue("UndoLand packet must be reliable", undoPackets[0].reliable)
        assertEquals(32, undoPackets[0].body.size)
        val bodyReader = WireReader(undoPackets[0].body)
        assertEquals(ownerId, bodyReader.uuid())
        assertEquals(expectedSessionId, bodyReader.uuid())

        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            app.getString(FeatureWorldToolsR.string.settings_parcel_admin_undo_terrain_requested),
            substring = true,
        ).assertIsDisplayed()

        // Connected non-manager disables Undo button
        emitParcel(app.host.session, sampleParcel(owner = otherId))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_terraform_undo").performScrollTo().assertIsNotEnabled()

        // A manager with retained parcel data during reconnect cannot dispatch Undo.
        emitParcel(app.host.session, parcel)
        configureSession(
            app.host.session,
            ConnectionState.RECONNECTING,
            selfId = ownerId,
            parcel = parcel,
            sessionId = expectedSessionId,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_terraform_undo").performScrollTo().assertIsNotEnabled()

        // Terminal disconnect deliberately resets the host's subview selections, so the
        // previous Terraform control must not remain actionable (or present).
        configureSession(app.host.session, ConnectionState.DISCONNECTED, selfId = ownerId, parcel = parcel)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            app.host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_PARCEL] == "general"
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_terraform_undo").assertDoesNotExist()
    }

    @Test
    fun terraformUndoHandlesSuddenDisconnectWithInlineErrorBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcel = sampleParcel(owner = ownerId)
        configureSession(app.host.session, ConnectionState.CONNECTED, selfId = ownerId, parcel = parcel)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }
        composeRule.waitForIdle()

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "terraform")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_land_mode_terraform")
            .performScrollTo()
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_terraform_undo").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_terraform_brush_accordion")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // Drop the underlying circuit while UI still reflects connected state to simulate a race
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        circuitField.set(app.host.session, null)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("parcel_terraform_undo").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("parcel_terraform_undo").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable),
            substring = true,
        ).assertIsDisplayed()
    }

    @Test
    fun highlightDenialUnderRlvaShowsNotAuthorizedDoesNotBlockReturnDialogAndClearsOnSuccess() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcel = sampleParcel(owner = ownerId)
        val controllerId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        configureSession(app.host.session, ConnectionState.CONNECTED, selfId = ownerId, parcel = parcel)
        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@edit=n")

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }
        composeRule.waitForIdle()

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "objects")
        composeRule.waitForIdle()

        val notAuthorizedText = app.getString(FeatureWorldToolsR.string.settings_parcel_admin_not_authorized)

        // Show Owner under RLVa @edit=n returns false and surfaces Not Authorized without Retry
        val _ = composeRule.onNodeWithTag("parcel_show_owner").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(notAuthorizedText, substring = true).assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(UiComponentsR.string.action_retry)).assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_objects_highlight_banner").assertDoesNotExist()

        // Return Others triggers preview highlight error without blocking the confirmation dialog
        val _ = composeRule.onNodeWithTag("parcel_return_others").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_confirm_return_others").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.action_cancel)).performClick()
        composeRule.waitForIdle()

        // Lifting RLVa restriction and highlighting again clears the prior error banner
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@edit=y")
        app.host.setRlvaEnabled(false)
        val _ = composeRule.onNodeWithTag("parcel_show_owner").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_admin_status_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_objects_highlight_banner").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun highlightAndOwnerRefreshDisconnectErrorsShowReconnectingBannerWithRetry() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcel = sampleParcel(owner = ownerId)
        configureSession(app.host.session, ConnectionState.CONNECTED, selfId = ownerId, parcel = parcel)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }
        composeRule.waitForIdle()

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "objects")
        composeRule.waitForIdle()

        val disconnectedText = app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)
        val retryText = app.getString(UiComponentsR.string.action_retry)

        // Disconnect while keeping parcel loaded
        configureSession(app.host.session, ConnectionState.RECONNECTING, selfId = ownerId, parcel = parcel)
        composeRule.waitForIdle()

        // Show Owner throws on disconnect and surfaces reconnecting error with Retry
        val _ = composeRule.onNodeWithTag("parcel_show_owner").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(disconnectedText, substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(retryText).assertIsDisplayed()

        // Reconnect and click Retry: highlight succeeds and clears the error banner
        configureSession(app.host.session, ConnectionState.CONNECTED, selfId = ownerId, parcel = parcel)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(retryText).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_admin_status_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_objects_highlight_banner").performScrollTo().assertIsDisplayed()

        // Disconnect again and tap Refresh Owners: surfaces reconnecting error with Retry
        configureSession(app.host.session, ConnectionState.RECONNECTING, selfId = ownerId, parcel = parcel)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_owners_refresh").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(disconnectedText, substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(retryText).assertIsDisplayed()

        // Reconnect and click Retry: refresh succeeds and clears the error banner
        configureSession(app.host.session, ConnectionState.CONNECTED, selfId = ownerId, parcel = parcel)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(retryText).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_admin_status_banner").assertDoesNotExist()
    }

    @Test
    fun experiencesRefreshDisconnectErrorShowsReconnectingBannerWithRetry() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcel = sampleParcel(owner = ownerId)
        configureSession(app.host.session, ConnectionState.CONNECTED, selfId = ownerId, parcel = parcel)

        composeRule.setContent {
            ParcelAdminScreen(host = app.host)
        }
        composeRule.waitForIdle()

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "experiences")
        composeRule.waitForIdle()

        setParcelExperiences(
            app.host.session,
            ParcelExperiencesState(
                parcelLocalId = parcel.localId,
                capabilitiesAvailable = true,
                error = "Failed to load parcel experiences.",
            ),
        )
        composeRule.waitForIdle()

        // Scroll to the Retry button while connected, then simulate connection dropping right as the user taps it
        val retryBtn = composeRule.onNodeWithTag("parcel_experiences_retry_btn").performScrollTo().assertIsDisplayed()
        composeRule.mainClock.autoAdvance = false
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (stateField.get(app.host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.RECONNECTING

        val _ = retryBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        val disconnectedText = app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(disconnectedText, substring = true).assertIsDisplayed()

        // Restore connection and click Retry on the status banner: refresh succeeds and clears the error banner
        configureSession(app.host.session, ConnectionState.CONNECTED, selfId = ownerId, parcel = parcel)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule.onNode(
            hasText(app.getString(UiComponentsR.string.action_retry)) and
                hasAnyAncestor(hasTestTag("parcel_admin_status_banner")),
        ).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_admin_status_banner").assertDoesNotExist()
    }
}
