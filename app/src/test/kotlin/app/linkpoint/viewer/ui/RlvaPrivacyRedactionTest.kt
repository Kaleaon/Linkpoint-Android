package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.terrain.TerrainPatch
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files
import java.util.Locale
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class RlvaPrivacyRedactionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    private fun applyRlvaCommand(app: TestLinkpointApp, objectId: UUID, command: String) {
        app.host.setRlvaEnabled(true)
        app.host.session.rlva.enabled = true
        val _ = app.host.session.rlva.processCommand(objectId, "RlvaPrivacyHud", command)
        setSessionFlow(app.host.session, "_rlvaRestrictions", app.host.session.rlva.activeRestrictions())
    }

    @Composable
    private fun rememberTestWorldScreenState(
        app: TestLinkpointApp,
        renderer: WorldRenderEngine,
    ): WorldScreenState {
        val host = app.host
        val owner = LocalLifecycleOwner.current
        val density = LocalDensity.current
        val focusManager = LocalFocusManager.current
        val inputModeManager = LocalInputModeManager.current
        val windowInfo = LocalWindowInfo.current
        val scope = rememberCoroutineScope()
        val hostWindowView = remember { View(app) }
        val backPreviewState = rememberPredictiveBackPreviewState()
        val status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
        )
        val state = remember(renderer, host) {
            WorldScreenState(
                host = host,
                renderer = renderer,
                selection = renderer to status,
                engineHolder = arrayOf(renderer),
                composedRendererHolder = arrayOf(renderer),
                ctx = app,
                focusManager = focusManager,
                hostWindowView = hostWindowView,
                scope = scope,
                isActiveFlow = MutableStateFlow(true),
                xrManager = OpenXrSessionManager(context = app, displayRotationProvider = { 0 }),
                gyroViewfinder = HandheldGyroViewfinderController(context = app, displayRotationProvider = { 0 }),
                gyroController = GyroCameraController(context = app, displayRotationProvider = { 0 }),
                decoupledYawState = DecoupledYawAccumulator(0f),
                dragAndStylusState = WorldDragAndStylusState(),
                worldBackPreviewState = backPreviewState,
                selectedSnapshotFormatState = mutableStateOf(SnapshotFormat.JPEG),
                selectedSnapshotResolutionState = mutableStateOf(SnapshotResolution.NATIVE),
                compositionGuideModeState = mutableStateOf(CompositionGuideMode.OFF),
                showAspectFrameMaskState = mutableStateOf(false),
                customSnapshotSizeState = mutableStateOf(CustomSnapshotSize()),
                phototoolsCaptureModeState = mutableStateOf(PhototoolsCaptureMode.PHOTO),
                selectedVideoResolutionState = mutableStateOf(VideoResolution.HD_720P),
                selectedVideoAudioModeState = mutableStateOf(VideoAudioMode.WORLD_AUDIO),
                selectedReplayWindowSecondsState = mutableIntStateOf(VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS),
                dockedDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                lastNonPeekDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                initialIsActive = true,
                initialLifecycleResumed = true,
            )
        }
        state.owner = owner
        state.density = density
        state.inputModeManager = inputModeManager
        state.windowInfo = windowInfo
        return state
    }

    @Test
    fun systemChatTranscriptRedactsResidentDerivedLinesAndKeepsGenericNoticesReadable() {
        val offerEntry = ChatEntry(
            id = 1L,
            kind = ChatKind.SYSTEM,
            fromId = null,
            fromName = "System",
            text = "Alice Secret offered you an item: Hidden Box",
            timestampMs = 1_000L,
        )
        val conferenceClosedEntry = ChatEntry(
            id = 2L,
            kind = ChatKind.SYSTEM,
            fromId = null,
            fromName = "System",
            text = "Conference \"Alice Secret's Conference\" closed (no longer active).",
            timestampMs = 2_000L,
        )
        val genericEntry = ChatEntry(
            id = 3L,
            kind = ChatKind.SYSTEM,
            fromId = null,
            fromName = "System",
            text = "Region restart in 5 minutes.",
            timestampMs = 3_000L,
        )

        val redactedOffer = offerEntry.toTranscriptMessage(hideNames = true, localizedFallback = "Resident")
        assertEquals("Resident offered you an item: Hidden Box", redactedOffer.bodyText)
        assertTrue(redactedOffer.namesHidden)
        assertFalse(redactedOffer.bodyText.contains("Alice"))

        val redactedConference = conferenceClosedEntry.toTranscriptMessage(hideNames = true, localizedFallback = "Resident")
        assertEquals("Conference \"Conference\" closed (no longer active).", redactedConference.bodyText)
        assertTrue(redactedConference.namesHidden)
        assertFalse(redactedConference.bodyText.contains("Alice"))

        val genericMsg = genericEntry.toTranscriptMessage(hideNames = true, localizedFallback = "Resident")
        assertEquals("Region restart in 5 minutes.", genericMsg.bodyText)
        assertFalse(genericMsg.namesHidden)

        // When hideNames is false, resident-derived lines remain visible.
        val visibleOffer = offerEntry.toTranscriptMessage(hideNames = false, localizedFallback = "Resident")
        assertEquals("Alice Secret offered you an item: Hidden Box", visibleOffer.bodyText)
        assertFalse(visibleOffer.namesHidden)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun slashCommandsGateNameTargetingUnderShowNamesAndRedactCoordsUnderShowLoc() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val dir = Files.createTempDirectory("linkpoint-rlva-slash-test").toFile()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
        val session = ViewerSession(
            http = http,
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
                server.start()
                val grid = Grid("local", "Linkpoint Local", server.endpoint.loginUrl)
                val login = LoginClient.login(http, LoginRequest(grid, "Privacy Tester", "local", deviceId = "dev-rlva-slash"))
                session.connect(login)

                val lockObj = UUID.randomUUID()
                val peerId = UUID(5L, 55L)
                session.scene.putForTest(
                    SimObject(
                        localId = 11L,
                        fullId = peerId,
                        pcode = PCode.AVATAR,
                        position = Vec3(132f, 130f, 30f),
                        text = "Alice Target",
                    ),
                )

                val deConfig = Configuration(app.resources.configuration).apply {
                    setLocale(Locale.GERMAN)
                }
                val deContext = app.createConfigurationContext(deConfig)
                val expectedLocalizedLookupError = deContext.getString(UiComponentsR.string.world_chat_error_resident_lookup_rlva)
                assertFalse(expectedLocalizedLookupError == "Resident lookup is restricted by RLVa")

                // Block @shownames=n: /tp2, /follow, /lookat must be blocked by RLVa.
                session.rlva.enabled = true
                val _ = session.rlva.processCommand(lockObj, "RlvaPrivacyHud", "@shownames=n")
                for (cmd in listOf("/tp2 Alice", "/follow Alice", "/lookat Alice")) {
                    val result = dispatchChatOrSlashCommandResult(session = session, raw = cmd, context = app)
                    assertTrue("Expected RLVa error for $cmd, got $result", result is SlashCommandDispatchResult.Error)
                    val localizedResult = dispatchChatOrSlashCommandResult(session = session, raw = cmd, context = deContext)
                    assertTrue("Expected localized RLVa error for $cmd, got $localizedResult", localizedResult is SlashCommandDispatchResult.Error)
                    assertEquals(expectedLocalizedLookupError, (localizedResult as SlashCommandDispatchResult.Error).message)
                }

                // Release @shownames and apply @showloc=n: /flr and /tp2cam must not leak numeric coordinates.
                val _ = session.rlva.processCommand(lockObj, "RlvaPrivacyHud", "@shownames=y")
                val _ = session.rlva.processCommand(lockObj, "RlvaPrivacyHud", "@showloc=n")
                val curPos = session.agentPosition.value ?: Vec3(128f, 128f, 30f)
                val patchX = curPos.x.toInt().coerceIn(0, 255) / 16
                val patchY = curPos.y.toInt().coerceIn(0, 255) / 16
                session.heightmap.put(TerrainPatch(patchX, patchY, FloatArray(16 * 16) { 24.5f }))

                val flrResult = dispatchChatOrSlashCommandResult(session = session, raw = "/flr", context = app)
                assertTrue("Expected Status for /flr, got $flrResult", flrResult is SlashCommandDispatchResult.Status)
                val flrStatus = (flrResult as SlashCommandDispatchResult.Status).message
                assertFalse("Expected /flr status to omit numeric altitude: $flrStatus", flrStatus.any { it.isDigit() })

                val expectedLocalizedFlr = deContext.getString(UiComponentsR.string.world_chat_status_teleport_ground_redacted)
                assertFalse(expectedLocalizedFlr == "Teleporting to ground")
                val localizedFlrResult = dispatchChatOrSlashCommandResult(session = session, raw = "/flr", context = deContext)
                assertTrue("Expected localized Status for /flr, got $localizedFlrResult", localizedFlrResult is SlashCommandDispatchResult.Status)
                val localizedFlrStatus = (localizedFlrResult as SlashCommandDispatchResult.Status).message
                assertEquals(expectedLocalizedFlr, localizedFlrStatus)
                assertFalse("Expected localized /flr status to omit numeric altitude: $localizedFlrStatus", localizedFlrStatus.any { it.isDigit() })

                val tp2camResult = dispatchChatOrSlashCommandResult(
                    session = session,
                    raw = "/tp2cam",
                    context = app,
                    cameraEyeProvider = { Vec3(142.3f, 99.8f, 250.4f) },
                )
                assertTrue("Expected Status for /tp2cam, got $tp2camResult", tp2camResult is SlashCommandDispatchResult.Status)
                val tp2camStatus = (tp2camResult as SlashCommandDispatchResult.Status).message
                assertFalse("Expected /tp2cam status to omit coordinates: $tp2camStatus", tp2camStatus.contains("142"))
                assertFalse("Expected /tp2cam status to omit coordinates: $tp2camStatus", tp2camStatus.contains("250"))

                val expectedLocalizedTp2cam = deContext.getString(UiComponentsR.string.world_chat_status_teleport_camera_redacted)
                assertFalse(expectedLocalizedTp2cam == "Teleporting to camera")
                val localizedTp2camResult = dispatchChatOrSlashCommandResult(
                    session = session,
                    raw = "/tp2cam",
                    context = deContext,
                    cameraEyeProvider = { Vec3(142.3f, 99.8f, 250.4f) },
                )
                assertTrue("Expected localized Status for /tp2cam, got $localizedTp2camResult", localizedTp2camResult is SlashCommandDispatchResult.Status)
                val localizedTp2camStatus = (localizedTp2camResult as SlashCommandDispatchResult.Status).message
                assertEquals(expectedLocalizedTp2cam, localizedTp2camStatus)
                assertFalse("Expected localized /tp2cam status to omit coordinates: $localizedTp2camStatus", localizedTp2camStatus.any { it.isDigit() })
            }
        } finally {
            scope.cancel()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun areaSearchResultRowRedactsNonSelfNamesAndSpatialInfoUnderRlva() {
        val selfId = UUID(8L, 1L)
        val otherAvatarId = UUID(8L, 2L)
        val ownerId = UUID(8L, 3L)

        val otherAvatarItem = AreaSearchItem(
            localId = 201L,
            fullId = otherAvatarId,
            name = "Alice Secret",
            hoverText = null,
            ownerName = "Alice Secret",
            isAvatar = true,
            isAttachment = false,
            isScripted = false,
            isLight = false,
            worldPos = Vec3(140f, 130f, 2500f),
            distanceMeters = 42.5f,
            ownerId = otherAvatarId,
        )
        val selfAvatarItem = otherAvatarItem.copy(
            localId = 202L,
            fullId = selfId,
            name = "Self Resident",
            ownerName = "Self Resident",
            ownerId = selfId,
        )
        val primItem = AreaSearchItem(
            localId = 203L,
            fullId = UUID(8L, 4L),
            name = "Marble Bench",
            hoverText = null,
            ownerName = "Bob Builder",
            isAvatar = false,
            isAttachment = false,
            isScripted = false,
            isLight = false,
            worldPos = Vec3(145f, 132f, 2500f),
            distanceMeters = 18.0f,
            creatorName = "Bob Builder",
            ownerId = ownerId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column {
                    AreaSearchResultRow(
                        item = otherAvatarItem,
                        isBeaconActive = false,
                        onToggleBeacon = {},
                        onFocus = {},
                        onTouch = {},
                        canShowNames = false,
                        canShowLocation = false,
                        selfId = selfId,
                        residentFallback = "Resident",
                    )
                    AreaSearchResultRow(
                        item = selfAvatarItem,
                        isBeaconActive = false,
                        onToggleBeacon = {},
                        onFocus = {},
                        onTouch = {},
                        canShowNames = false,
                        canShowLocation = false,
                        selfId = selfId,
                        residentFallback = "Resident",
                    )
                    AreaSearchResultRow(
                        item = primItem,
                        isBeaconActive = false,
                        onToggleBeacon = {},
                        onFocus = {},
                        onTouch = {},
                        canShowNames = false,
                        canShowLocation = false,
                        selfId = selfId,
                        residentFallback = "Resident",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Non-self avatar and owner names must be redacted.
        assertEquals(0, composeRule.onAllNodesWithText("Alice Secret", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Bob Builder", substring = true).fetchSemanticsNodes().size)
        // Coordinates and distance must be hidden under @showloc=n.
        assertEquals(0, composeRule.onAllNodesWithText("2500", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("42.5m", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("18.0m", substring = true).fetchSemanticsNodes().size)
        // Self avatar and object names remain visible.
        val _ = composeRule.onNodeWithText("Self Resident", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Marble Bench", substring = true).assertIsDisplayed()
    }

    @Test
    fun syncPrivacyAndRlvaPoliciesGatesWorldAndHudHoverTextAndSpatialPins() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        val lockObj = UUID.randomUUID()

        host.setPrivacyShieldManualEnabled(false)
        host.setRlvaEnabled(true)
        host.session.rlva.enabled = true
        val _ = host.session.rlva.processCommand(lockObj, "RlvaPrivacyHud", "@clear")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())

        composeRule.setContent {
            val state = rememberTestWorldScreenState(app = app, renderer = renderer)
            with(state) {
                SyncPrivacyAndRlvaPolicies()
            }
        }
        composeRule.waitForIdle()

        assertTrue(renderer.showWorldHoverTextLabels)
        assertTrue(renderer.showHudHoverTextLabels)
        assertTrue(renderer.showSpatialPinLabels)

        // @showhovertextworld=n hides world hovertext only.
        applyRlvaCommand(app, lockObj, "@showhovertextworld=n")
        composeRule.waitForIdle()
        assertFalse(renderer.showWorldHoverTextLabels)
        assertTrue(renderer.showHudHoverTextLabels)

        // @showhovertexthud=n hides HUD hovertext only.
        applyRlvaCommand(app, lockObj, "@showhovertextworld=y")
        applyRlvaCommand(app, lockObj, "@showhovertexthud=n")
        composeRule.waitForIdle()
        assertTrue(renderer.showWorldHoverTextLabels)
        assertFalse(renderer.showHudHoverTextLabels)

        // @showhovertextall=n hides both world and HUD hovertext.
        applyRlvaCommand(app, lockObj, "@showhovertextall=n")
        composeRule.waitForIdle()
        assertFalse(renderer.showWorldHoverTextLabels)
        assertFalse(renderer.showHudHoverTextLabels)

        // @showloc=n hides spatial pin labels.
        applyRlvaCommand(app, lockObj, "@showloc=n")
        composeRule.waitForIdle()
        assertFalse(renderer.showSpatialPinLabels)

        // Clearing RLVa restores all flags, then Privacy Shield suppresses them again.
        applyRlvaCommand(app, lockObj, "@clear")
        composeRule.waitForIdle()
        assertTrue(renderer.showWorldHoverTextLabels)
        assertTrue(renderer.showHudHoverTextLabels)
        assertTrue(renderer.showSpatialPinLabels)

        host.setPrivacyShieldManualEnabled(true)
        composeRule.waitForIdle()
        assertFalse(renderer.showWorldHoverTextLabels)
        assertFalse(renderer.showHudHoverTextLabels)
        assertFalse(renderer.showSpatialPinLabels)
    }

    @Test
    fun worldActionSheetRedactsWorldAndHudHoverTextAndFallbackNameIndependently() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObj = UUID.randomUUID()
        val worldObjId = UUID.randomUUID()
        val hudObjId = UUID.randomUUID()

        val worldObj = SimObject(
            localId = 801L,
            fullId = worldObjId,
            pcode = PCode.PRIM,
            position = Vec3(128f, 128f, 30f),
            text = "Secret World Hovertext",
        )
        val hudObj = SimObject(
            localId = 802L,
            fullId = hudObjId,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP,
            position = Vec3.ZERO,
            text = "Private HUD Hovertext",
        )

        // Direct unit check on resolveObjectDisplayName fallback gating.
        assertEquals(
            "Unnamed object",
            resolveObjectDisplayName(
                obj = worldObj,
                props = null,
                knownNames = emptyMap(),
                fallbackLabel = "Unnamed object",
                allowHoverTextFallback = false,
            ),
        )
        assertEquals(
            "Secret World Hovertext",
            resolveObjectDisplayName(
                obj = worldObj,
                props = null,
                knownNames = emptyMap(),
                fallbackLabel = "Unnamed object",
                allowHoverTextFallback = true,
            ),
        )

        host.session.scene.putForTest(worldObj)
        host.session.scene.putForTest(hudObj)

        val worldHit = WorldPicker.defaultTouchHit(
            obj = worldObj,
            worldPos = worldObj.position,
            distance = 4f,
        )
        val hudHit = WorldPicker.defaultTouchHit(
            obj = hudObj,
            worldPos = Vec3.ZERO,
            distance = 0f,
        )

        val activeHit = mutableStateOf(worldHit)
        applyRlvaCommand(app, lockObj, "@clear")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = host,
                    hit = activeHit.value,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        // World hovertext is visible initially.
        assertTrue(composeRule.onAllNodesWithText("Secret World Hovertext", substring = true).fetchSemanticsNodes().isNotEmpty())

        // @showhovertextworld=n hides world hovertext and fallback name, but HUD hovertext remains visible.
        applyRlvaCommand(app, lockObj, "@showhovertextworld=n")
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithText("Secret World Hovertext", substring = true).fetchSemanticsNodes().size)

        activeHit.value = hudHit
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Private HUD Hovertext", substring = true).fetchSemanticsNodes().isNotEmpty())

        // @showhovertexthud=n hides HUD hovertext while allowing world hovertext.
        applyRlvaCommand(app, lockObj, "@showhovertextworld=y")
        applyRlvaCommand(app, lockObj, "@showhovertexthud=n")
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithText("Private HUD Hovertext", substring = true).fetchSemanticsNodes().size)

        activeHit.value = worldHit
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Secret World Hovertext", substring = true).fetchSemanticsNodes().isNotEmpty())

        // Per-object @showhovertext:<uuid>=n hides only that object's hovertext.
        applyRlvaCommand(app, lockObj, "@clear")
        applyRlvaCommand(app, lockObj, "@showhovertext:$worldObjId=n")
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithText("Secret World Hovertext", substring = true).fetchSemanticsNodes().size)

        activeHit.value = hudHit
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Private HUD Hovertext", substring = true).fetchSemanticsNodes().isNotEmpty())

        // Clean up RLVa restrictions on shared test host.
        applyRlvaCommand(app, lockObj, "@clear")
    }
}
