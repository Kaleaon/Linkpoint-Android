package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelOverlayFlags
import app.linkpoint.core.model.ParcelOverlayGrid
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParcelBoundsSelectorUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    private fun sampleParcel(owner: UUID? = ownerId) = ParcelInfo(
        localId = 14,
        name = "Harbor Lot",
        description = "Waterfront parcel",
        areaSqm = 1024,
        ownerId = owner,
        maxPrims = 351,
        totalPrims = 12,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = ParcelFlags.ALLOW_FLY,
    )

    @Suppress("UNCHECKED_CAST")
    private fun configureSession(
        session: ViewerSession,
        state: ConnectionState,
        selfId: UUID,
        parcel: ParcelInfo? = null,
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = state

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val parcelField = ViewerSession::class.java.getDeclaredField("_parcel")
        parcelField.isAccessible = true
        (parcelField.get(session) as MutableStateFlow<ParcelInfo?>).value = parcel

        val regionField = ViewerSession::class.java.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Sandbox Plaza",
            handle = 0L,
            access = 21,
            regionFlags = 0L,
        )

        val overlayField = ViewerSession::class.java.getDeclaredField("_parcelOverlay")
        overlayField.isAccessible = true
        val sampleQuadrant = ByteArray(ParcelOverlayGrid.QUADRANT_SIZE) {
            (ParcelOverlayFlags.OWNERSHIP_SELF or ParcelOverlayFlags.WEST_LINE or ParcelOverlayFlags.SOUTH_LINE).toByte()
        }
        (overlayField.get(session) as MutableStateFlow<ParcelOverlayGrid>).value =
            ParcelOverlayGrid.EMPTY.withQuadrant(0, sampleQuadrant)

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = if (state == ConnectionState.CONNECTED) {
            Circuit(
                scope = testScope,
                remote = InetSocketAddress("127.0.0.1", 9001),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
        } else {
            null
        }
        circuitField.set(session, activeCircuit)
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
    fun dragSelectionSnapsTo4mGridUpdatesAreaAndMeets48dpTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = parcel)

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ParcelBoundsSelectorSection(
                    host = app.host,
                    parcel = parcel,
                    onFeedback = {},
                )
            }
        }

        // Before selection, Subdivide & Join are disabled and area shows placeholder
        val _ = composeRule.onNodeWithTag("parcel_subdivide_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_join_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_selection_area_text").assertTextContains("—", substring = true)

        // Verify 48dp minimum heights on interactive controls
        val controlTags = listOf(
            "parcel_grid_mode_select",
            "parcel_grid_mode_pan",
            "parcel_grid_zoom_in",
            "parcel_grid_zoom_out",
            "parcel_grid_reset",
            "parcel_subdivide_btn",
            "parcel_join_btn",
        )
        for (tag in controlTags) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("Expected $tag height >= 48dp, got ${bounds.height}", bounds.height >= 48.dp)
        }

        // Drag across the 2D parcel grid canvas (from 25%, 75% to 50%, 50%)
        val _ = composeRule.onNodeWithTag("parcel_grid_canvas").performScrollTo().performTouchInput {
            swipe(
                start = Offset(width * 0.25f, height * 0.75f),
                end = Offset(width * 0.50f, height * 0.50f),
                durationMillis = 120L,
            )
        }
        composeRule.waitForIdle()

        // Bounds & area updated to 4m-snapped values (touch slop shifts start slightly, all edges must be 4m multiples)
        val boundsNode = composeRule.onNodeWithTag("parcel_selection_bounds_text").fetchSemanticsNode()
        val boundsText = boundsNode.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }
        val match = Regex("""W (\d+)m · S (\d+)m · E (\d+)m · N (\d+)m""").find(boundsText)
        assertTrue("Expected 4m-snapped bounds format, got: $boundsText", match != null)
        val (w, s, e, n) = match!!.destructured.let { listOf(it.component1().toInt(), it.component2().toInt(), it.component3().toInt(), it.component4().toInt()) }
        assertEquals(0, w % 4)
        assertEquals(0, s % 4)
        assertEquals(0, e % 4)
        assertEquals(0, n % 4)
        assertTrue(w < e && s < n)
        assertEquals(128, e)
        assertEquals(128, n)
        val expectedArea = BuyLandModalDefaults.formatWholeNumber((e - w) * (n - s))
        val _ = composeRule.onNodeWithTag("parcel_selection_area_text").assertTextContains("$expectedArea m²", substring = true)
        val _ = composeRule.onNodeWithTag("parcel_subdivide_btn").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("parcel_join_btn").assertIsEnabled()

        // Zoom in updates zoom indicator, Reset clears selection and restores 1.0x
        val _ = composeRule.onNodeWithTag("parcel_grid_zoom_in").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_grid_zoom_label").assertTextContains("1.5×", substring = true)

        val _ = composeRule.onNodeWithTag("parcel_grid_reset").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_grid_zoom_label").assertTextContains("1.0×", substring = true)
        val _ = composeRule.onNodeWithTag("parcel_selection_area_text").assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("parcel_subdivide_btn").assertIsNotEnabled()
    }

    @Test
    fun disablesSubdivideAndJoinWhenDisconnectedOrUnauthorized() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        val presetBounds = ParcelSelectionBounds(16f, 16f, 48f, 48f)

        // Disconnected
        configureSession(app.host.session, ConnectionState.DISCONNECTED, ownerId, parcel = parcel)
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
        val _ = composeRule.onNodeWithTag("parcel_bounds_reconnecting_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_subdivide_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_join_btn").assertIsNotEnabled()
    }

    @Test
    fun disablesSubdivideAndJoinWhenConnectedButUnauthorized() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val otherParcel = sampleParcel(owner = otherId)
        val presetBounds = ParcelSelectionBounds(16f, 16f, 48f, 48f)

        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = otherParcel)
        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ParcelBoundsSelectorSection(
                    host = app.host,
                    parcel = otherParcel,
                    onFeedback = {},
                    initialSelection = presetBounds,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("parcel_bounds_unauthorized_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_subdivide_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_join_btn").assertIsNotEnabled()
    }

    @Test
    fun subdivideRequiresConfirmationAndSurfacesParcelPropertiesConfirmation() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        val presetBounds = ParcelSelectionBounds(16f, 32f, 48f, 64f)
        val feedbackEvents = mutableListOf<AsyncActionFeedback>()

        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = parcel)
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

        val _ = composeRule.onNodeWithTag("parcel_subdivide_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_confirm_subdivide").assertIsDisplayed()

        // Confirm subdivide
        val _ = composeRule.onNodeWithTag("parcel_confirm_subdivide").performClick()
        composeRule.waitForIdle()
        assertTrue(
            feedbackEvents.any {
                it is AsyncActionFeedback.Running &&
                    it.label.orEmpty().contains("Sending subdivide request", ignoreCase = true)
            },
        )

        // Simulate ParcelProperties update from simulator
        bumpParcelRevision(app.host.session)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            feedbackEvents.any {
                it is AsyncActionFeedback.Success && it.message.contains("Parcel subdivided", ignoreCase = true)
            }
        }
        val lastEvent = feedbackEvents.last()
        assertTrue(
            lastEvent is AsyncActionFeedback.Success && lastEvent.message.contains("Parcel subdivided", ignoreCase = true),
        )
    }

    @Test
    fun joinRequiresConfirmationAndSurfacesSimulatorAlertAndClearsSelection() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        val presetBounds = ParcelSelectionBounds(0f, 0f, 64f, 64f)
        val feedbackEvents = mutableListOf<AsyncActionFeedback>()

        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = parcel)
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

        val _ = composeRule.onNodeWithTag("parcel_join_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_confirm_join").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_confirm_join").performClick()
        composeRule.waitForIdle()

        // Simulate simulator AlertMessage rejection
        val simError = "Unable to join parcels with different owners."
        emitSimulatorAlert(app.host.session, simError)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            feedbackEvents.any { it is AsyncActionFeedback.Error && it.message == simError }
        }
        assertEquals(AsyncActionFeedback.Error(simError), feedbackEvents.last())
        composeRule.waitForIdle()
        // Stale selection cleared after rejection
        val _ = composeRule.onNodeWithTag("parcel_selection_area_text").assertTextContains("—", substring = true)
    }

    @Test
    fun buildParcelGridCanvasSemanticsPopulatesDescriptionsAndCustomActions() {
        val triggered = mutableListOf<String>()
        val config = SemanticsConfiguration()
        val builder = ParcelGridAccessibility.buildParcelGridCanvasSemantics(
            canvasDescription = "Parcel Bounds Selector (4m Grid)",
            canvasState = "Select · 1.0× · W 16m · S 16m · E 32m · N 32m",
            panNorthLabel = "Pan north",
            panSouthLabel = "Pan south",
            panEastLabel = "Pan east",
            panWestLabel = "Pan west",
            zoomInLabel = "Zoom In",
            zoomOutLabel = "Zoom Out",
            selectLabel = "Select",
            resetLabel = "Reset",
            onPanNorth = { triggered += "north" },
            onPanSouth = { triggered += "south" },
            onPanEast = { triggered += "east" },
            onPanWest = { triggered += "west" },
            onZoomIn = { triggered += "zoom_in" },
            onZoomOut = { triggered += "zoom_out" },
            onSelect = { triggered += "select" },
            onReset = { triggered += "reset" },
        )
        config.builder()

        assertEquals(
            listOf("Parcel Bounds Selector (4m Grid)"),
            config[SemanticsProperties.ContentDescription],
        )
        assertEquals(
            "Select · 1.0× · W 16m · S 16m · E 32m · N 32m",
            config[SemanticsProperties.StateDescription],
        )
        val actions = config[SemanticsActions.CustomActions]
        assertEquals(
            listOf("Pan north", "Pan south", "Pan east", "Pan west", "Zoom In", "Zoom Out", "Select", "Reset"),
            actions.map { it.label },
        )
        actions.forEach { action ->
            assertTrue("Expected custom action ${action.label} to return true", action.action())
        }
        assertEquals(
            listOf("north", "south", "east", "west", "zoom_in", "zoom_out", "select", "reset"),
            triggered,
        )
    }

    @Test
    fun handleParcelGridKeyEventRoutesDirectionalZoomConfirmResetAndIgnoresKeyUp() {
        val events = mutableListOf<String>()
        fun dispatch(key: Key, type: KeyEventType = KeyEventType.KeyDown): Boolean = ParcelGridAccessibility.handleParcelGridKeyEvent(
            key = key,
            type = type,
            onMoveNorth = { events += "north" },
            onMoveSouth = { events += "south" },
            onMoveEast = { events += "east" },
            onMoveWest = { events += "west" },
            onZoomIn = { events += "zoom_in" },
            onZoomOut = { events += "zoom_out" },
            onConfirm = { events += "confirm" },
            onReset = { events += "reset" },
        )

        assertTrue(dispatch(Key.DirectionUp))
        assertTrue(dispatch(Key.DirectionDown))
        assertTrue(dispatch(Key.DirectionRight))
        assertTrue(dispatch(Key.DirectionLeft))
        assertTrue(dispatch(Key.Plus))
        assertTrue(dispatch(Key.Minus))
        assertTrue(dispatch(Key.Enter))
        assertTrue(dispatch(Key.Spacebar))
        assertTrue(dispatch(Key.R))
        assertTrue(dispatch(Key.Escape))

        assertFalse(dispatch(Key.DirectionUp, KeyEventType.KeyUp))
        assertFalse(dispatch(Key.Enter, KeyEventType.KeyUp))
        assertFalse(dispatch(Key.A, KeyEventType.KeyDown))

        assertEquals(
            listOf("north", "south", "east", "west", "zoom_in", "zoom_out", "confirm", "confirm", "reset", "reset"),
            events,
        )
    }

    @Test
    fun keyboardPanAndSelectionClampToRegionOn4mGrid() {
        // At 1x zoom, viewport spans full 256m so center stays at 128m
        assertEquals(128f to 128f, ParcelGridAccessibility.panCenter(128f, 128f, 32f, -32f, zoom = 1f))

        // At 2x zoom, valid center range is 64..192 on 4m boundaries
        assertEquals(192f to 64f, ParcelGridAccessibility.panCenter(184f, 72f, 32f, -32f, zoom = 2f))

        // At 1.5x zoom, clamped center still lands on 4m boundaries
        val (clampedX, clampedY) = ParcelGridAccessibility.panCenter(160f, 96f, 64f, -64f, zoom = 1.5f)
        assertTrue(ParcelSelectionBounds.isAlignedToGrid(clampedX))
        assertTrue(ParcelSelectionBounds.isAlignedToGrid(clampedY))
        assertTrue(clampedX in 0f..256f && clampedY in 0f..256f)

        // Initializing selection with null creates a valid 4m-snapped 16x16 box
        val initial = ParcelGridAccessibility.nudgeOrInitSelection(null, centerX = 128f, centerY = 128f, deltaX = 4f, deltaY = 0f)
        assertTrue(initial.isValid())
        assertEquals(ParcelSelectionBounds(120f, 120f, 136f, 136f), initial)

        // Nudging clamps to 0..256 without shrinking or going off-grid
        val eastClamped = ParcelGridAccessibility.nudgeOrInitSelection(
            current = ParcelSelectionBounds(240f, 0f, 256f, 16f),
            centerX = 128f,
            centerY = 128f,
            deltaX = 16f,
            deltaY = -16f,
        )
        assertTrue(eastClamped.isValid())
        assertEquals(ParcelSelectionBounds(240f, 0f, 256f, 16f), eastClamped)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun parcelGridCanvasExposesSemanticsFocusabilityAndKeyboardControls() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = parcel)

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ParcelBoundsSelectorSection(
                    host = app.host,
                    parcel = parcel,
                    onFeedback = {},
                )
            }
        }

        val canvasNode = composeRule.onNodeWithTag("parcel_grid_canvas").performScrollTo()
        val semantics = canvasNode.fetchSemanticsNode().config
        assertTrue(
            "Expected parcel_grid_canvas to be focusable",
            semantics.contains(SemanticsProperties.Focused),
        )
        assertTrue(
            "Expected non-empty contentDescription",
            semantics[SemanticsProperties.ContentDescription].any { it.isNotBlank() },
        )
        assertTrue(
            "Expected non-empty stateDescription",
            semantics[SemanticsProperties.StateDescription].isNotBlank(),
        )
        val actions = semantics[SemanticsActions.CustomActions]
        assertEquals(8, actions.size)

        // Keyboard focus + D-pad capture + arrow key initializes 4m-snapped selection, Plus zooms in, R resets
        val _ = canvasNode.requestFocus().performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.DirectionRight)
            pressKey(Key.Plus)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_selection_bounds_text").assertTextContains("W 120m · S 120m · E 136m · N 136m", substring = true)
        val _ = composeRule.onNodeWithTag("parcel_grid_zoom_label").assertTextContains("1.5×", substring = true)

        val _ = canvasNode.performKeyInput {
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_selection_bounds_text").assertTextContains("W 124m · S 120m · E 140m · N 136m", substring = true)

        val _ = canvasNode.performKeyInput {
            pressKey(Key.R)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_grid_zoom_label").assertTextContains("1.0×", substring = true)
        val _ = composeRule.onNodeWithTag("parcel_selection_area_text").assertTextContains("—", substring = true)

        // TalkBack custom action Select initializes selection at center
        val selectAction = canvasNode.fetchSemanticsNode().config[SemanticsActions.CustomActions]
            .first { it.label == "Select" }
        composeRule.runOnIdle {
            assertTrue(selectAction.action())
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_selection_bounds_text").assertTextContains("W 120m · S 120m · E 136m · N 136m", substring = true)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun keyboardConfirmWhileDisconnectedSelectsBoundsWithoutThrowing() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        configureSession(app.host.session, ConnectionState.DISCONNECTED, ownerId, parcel = parcel)

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ParcelBoundsSelectorSection(
                    host = app.host,
                    parcel = parcel,
                    onFeedback = {},
                )
            }
        }

        val canvasNode = composeRule.onNodeWithTag("parcel_grid_canvas").performScrollTo()
        val _ = canvasNode.requestFocus().performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.Enter)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_selection_bounds_text").assertTextContains("W 120m · S 120m · E 136m · N 136m", substring = true)
        val _ = composeRule.onNodeWithTag("parcel_subdivide_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_join_btn").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "+de")
    fun compact360DpComfortableDensityAnd2xFontScaleWrapParcelZoomBarWithoutResetEllipsis() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = parcel)
        val comfortableLayout = LayoutPacks.ALL.first { it.densityProfile == DensityProfile.COMFORTABLE }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = comfortableLayout) {
                    Box(modifier = Modifier.width(360.dp)) {
                        ThemedToolPanel(
                            title = "Parzellengrenzen",
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                ParcelBoundsSelectorSection(
                                    host = app.host,
                                    parcel = parcel,
                                    onFeedback = {},
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val sectionBounds = composeRule.onNodeWithTag("parcel_bounds_selector_section").getUnclippedBoundsInRoot()
        val zoomOutNode = composeRule.onNodeWithTag("parcel_grid_zoom_out")
        val zoomLabelNode = composeRule.onNodeWithTag("parcel_grid_zoom_label")
        val zoomInNode = composeRule.onNodeWithTag("parcel_grid_zoom_in")
        val resetNode = composeRule.onNodeWithTag("parcel_grid_reset")

        val _ = zoomOutNode.performScrollTo().assertIsDisplayed()
        val _ = zoomLabelNode.performScrollTo().assertIsDisplayed()
        val _ = zoomInNode.performScrollTo().assertIsDisplayed()
        val _ = resetNode.performScrollTo().assertIsDisplayed().assertTextContains("Zurücksetzen")

        val zoomOutBounds = zoomOutNode.getUnclippedBoundsInRoot()
        val zoomLabelBounds = zoomLabelNode.getUnclippedBoundsInRoot()
        val zoomInBounds = zoomInNode.getUnclippedBoundsInRoot()
        val resetBounds = resetNode.getUnclippedBoundsInRoot()

        val allNodes = listOf(
            "parcel_grid_zoom_out" to zoomOutBounds,
            "parcel_grid_zoom_label" to zoomLabelBounds,
            "parcel_grid_zoom_in" to zoomInBounds,
            "parcel_grid_reset" to resetBounds,
        )
        for ((tag, bounds) in allNodes) {
            assertTrue(
                "Expected $tag left (${bounds.left}) >= section left (${sectionBounds.left})",
                bounds.left >= sectionBounds.left - 0.5.dp,
            )
            assertTrue(
                "Expected $tag right (${bounds.right}) <= section right (${sectionBounds.right})",
                bounds.right <= sectionBounds.right + 0.5.dp,
            )
        }

        for ((tag, bounds) in listOf(
            "parcel_grid_zoom_out" to zoomOutBounds,
            "parcel_grid_zoom_in" to zoomInBounds,
            "parcel_grid_reset" to resetBounds,
        )) {
            assertTrue("Expected $tag width >= 48.dp, was ${bounds.width}", bounds.width >= 48.dp)
            assertTrue("Expected $tag height >= 48.dp, was ${bounds.height}", bounds.height >= 48.dp)
        }

        // Verify no pairwise overlap
        for (i in allNodes.indices) {
            for (j in i + 1 until allNodes.size) {
                val (nameA, a) = allNodes[i]
                val (nameB, b) = allNodes[j]
                val horizontalOverlap = a.left < b.right - 0.5.dp && b.left < a.right - 0.5.dp
                val verticalOverlap = a.top < b.bottom - 0.5.dp && b.top < a.bottom - 0.5.dp
                assertFalse("Expected no overlap for $nameA vs $nameB: a=$a, b=$b", horizontalOverlap && verticalOverlap)
            }
        }

        // Verify zoom-out, zoom readout, and zoom-in stay visually paired on the same row
        assertTrue(
            "Expected zoom controls to remain on the same row: out=$zoomOutBounds, in=$zoomInBounds",
            zoomOutBounds.top < zoomInBounds.bottom && zoomInBounds.top < zoomOutBounds.bottom,
        )
        assertTrue(
            "Expected zoom label between zoom-out and zoom-in: out=$zoomOutBounds, label=$zoomLabelBounds, in=$zoomInBounds",
            zoomOutBounds.right <= zoomLabelBounds.left + 0.5.dp && zoomLabelBounds.right <= zoomInBounds.left + 0.5.dp,
        )

        // Verify Reset wraps below the zoom group without ellipsis or horizontal clipping
        assertTrue(
            "Expected parcel_grid_reset to wrap below zoom row at 360dp COMFORTABLE 2.0x " +
                "(section=$sectionBounds, out=$zoomOutBounds, label=$zoomLabelBounds, in=$zoomInBounds, reset=$resetBounds)",
            resetBounds.top >= zoomOutBounds.bottom - 0.5.dp,
        )
        assertParcelButtonTextNotClipped("parcel_grid_reset", resetNode)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640x360BoundsParcelGridToSquareInsideViewport() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = parcel)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ParcelBoundsSelectorSection(
                        host = app.host,
                        parcel = parcel,
                        onFeedback = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sectionBounds = composeRule.onNodeWithTag("parcel_bounds_selector_section").getUnclippedBoundsInRoot()
        val canvasBounds = composeRule.onNodeWithTag("parcel_grid_canvas").performScrollTo().getUnclippedBoundsInRoot()

        assertTrue(
            "Expected parcel_grid_canvas height < 220dp on 640x360dp landscape, got ${canvasBounds.height}",
            canvasBounds.height < 220.dp,
        )
        assertTrue(
            "Expected parcel_grid_canvas to fit within 360dp viewport height, got ${canvasBounds.height}",
            canvasBounds.height < 360.dp,
        )
        assertEquals(
            "Expected parcel_grid_canvas to keep exact 1:1 square aspect ratio",
            canvasBounds.width.value,
            canvasBounds.height.value,
            1.5f,
        )

        val leftInset = canvasBounds.left - sectionBounds.left
        val rightInset = sectionBounds.right - canvasBounds.right
        assertEquals(
            "Expected bounded parcel_grid_canvas to be horizontally centered (left=$leftInset, right=$rightInset)",
            leftInset.value,
            rightInset.value,
            2.0f,
        )

        for (tag in listOf("parcel_grid_mode_select", "parcel_grid_mode_pan", "parcel_grid_reset")) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("Expected $tag height >= 48dp, got ${bounds.height}", bounds.height >= 48.dp)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun narrow320DpAt2xFontScaleWrapsParcelLegendDotsWithoutClipping() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = parcel)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        ParcelBoundsSelectorSection(
                            host = app.host,
                            parcel = parcel,
                            onFeedback = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val sectionBounds = composeRule.onNodeWithTag("parcel_bounds_selector_section").getUnclippedBoundsInRoot()
        val legendLabels = listOf(
            app.getString(FeatureWorldToolsR.string.settings_parcel_bounds_legend_self),
            app.getString(FeatureWorldToolsR.string.settings_parcel_bounds_legend_group),
            app.getString(FeatureWorldToolsR.string.settings_parcel_bounds_legend_other),
            app.getString(FeatureWorldToolsR.string.settings_parcel_bounds_legend_avatar),
        )
        for (label in legendLabels) {
            val node = composeRule.onNodeWithText(label, useUnmergedTree = true).performScrollTo()
            val _ = node.assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("Expected legend '$label' width > 0dp, got ${bounds.width}", bounds.width > 0.dp)
            assertTrue("Expected legend '$label' height > 0dp, got ${bounds.height}", bounds.height > 0.dp)
            assertTrue(
                "Expected legend '$label' right (${bounds.right}) <= section right (${sectionBounds.right})",
                bounds.right <= sectionBounds.right + 1.dp,
            )
            assertParcelButtonTextNotClipped("legend:$label", node)
        }
    }

    @Test
    fun parcelGridCanvasRegistersCapSafeSystemGestureExclusionAndClearsWhenDismissed() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = parcel)

        var hostView: View? = null
        var showSelector by mutableStateOf(true)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                if (showSelector) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        ParcelBoundsSelectorSection(
                            host = app.host,
                            parcel = parcel,
                            onFeedback = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val density = composeRule.density.density
        val canvasNode = composeRule.onNodeWithTag("parcel_grid_canvas")
        val _ = canvasNode.performScrollTo().assertIsDisplayed()
        val canvasBounds = canvasNode.getUnclippedBoundsInRoot()

        val rects = view.systemGestureExclusionRects
        assertEquals("Expected one systemGestureExclusion rect for parcel_grid_canvas", 1, rects.size)
        val rect = rects.single()
        val canvasHeightPx = (canvasBounds.bottom.value - canvasBounds.top.value) * density
        val expectedHeightPx = min(canvasHeightPx, 200f * density)
        val expectedCenterYPx = ((canvasBounds.top.value + canvasBounds.bottom.value) * 0.5f) * density
        val actualCenterYPx = (rect.top + rect.bottom) * 0.5f
        assertTrue(
            "Parcel grid exclusion height (${rect.height() / density}dp) must stay within 200dp cap",
            rect.height() / density <= 200.5f,
        )
        assertTrue(
            "Parcel grid exclusion height (${rect.height()}) should match capped height ($expectedHeightPx)",
            abs(rect.height() - expectedHeightPx) <= 2f,
        )
        assertTrue(
            "Parcel grid exclusion rect must stay vertically centered (actual=$actualCenterYPx, expected=$expectedCenterYPx)",
            abs(actualCenterYPx - expectedCenterYPx) <= 2f,
        )

        composeRule.runOnUiThread { showSelector = false }
        composeRule.waitForIdle()
        assertTrue(
            "Dismissed parcel grid must clear systemGestureExclusion rects, found ${view.systemGestureExclusionRects}",
            view.systemGestureExclusionRects.isEmpty(),
        )
    }

    @Test
    fun terrainSelectionControlsEnableOnlyWhenConnectedPermittedAndSelected() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = parcel)

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ParcelBoundsSelectorSection(
                    host = app.host,
                    parcel = parcel,
                    onFeedback = {},
                )
            }
        }

        // Before selection, Apply is disabled while Undo is enabled for permitted connected users
        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_card").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_apply_btn").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_undo_btn").performScrollTo().assertIsEnabled()

        // Verify 48dp minimum touch targets on all new terrain controls
        val terrainTags = TerraformAction.entries.map { "parcel_selection_terrain_action_${it.name.lowercase()}" } +
            listOf(
                "parcel_selection_terrain_strength_small",
                "parcel_selection_terrain_strength_medium",
                "parcel_selection_terrain_strength_large",
                "parcel_selection_terrain_apply_btn",
                "parcel_selection_terrain_undo_btn",
            )
        for (tag in terrainTags) {
            val bounds = composeRule.onNodeWithTag(tag).performScrollTo().getUnclippedBoundsInRoot()
            assertTrue("Expected $tag height >= 48dp, got ${bounds.height}", bounds.height >= 48.dp)
        }

        // Switching region to blockTerraform = true disables Apply and Undo and shows inline notice
        val regionField = ViewerSession::class.java.getDeclaredField("_region")
        regionField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val regionFlow = regionField.get(app.host.session) as MutableStateFlow<RegionInfo?>
        regionFlow.value = RegionInfo(
            name = "Locked Region",
            handle = 0L,
            access = 21,
            regionFlags = RegionFlags.BLOCK_TERRAFORM,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_blocked_notice").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_apply_btn").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_undo_btn").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun terrainSelectionSmallApplySucceedsAndUndoPreservesSelection() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        val smallBounds = ParcelSelectionBounds(16f, 16f, 32f, 32f) // 256 m² (no confirm dialog)
        val feedbackEvents = mutableListOf<AsyncActionFeedback>()
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = parcel)

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ParcelBoundsSelectorSection(
                    host = app.host,
                    parcel = parcel,
                    onFeedback = { feedbackEvents.add(it) },
                    initialSelection = smallBounds,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_action_raise").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_strength_large").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_apply_btn").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()

        // <= 256 m² non-Revert applies immediately without confirmation dialog and preserves selection
        composeRule.onNodeWithTag("parcel_confirm_terrain_apply").assertDoesNotExist()
        assertTrue(
            "Expected Success feedback after applying Raise, got $feedbackEvents",
            feedbackEvents.last() is AsyncActionFeedback.Success,
        )
        val _ = composeRule.onNodeWithTag("parcel_selection_area_text").performScrollTo().assertTextContains("256 m²", substring = true)

        // Tapping Undo Last Terrain Edit invokes undoTerraform() and shows success feedback
        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_undo_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(
            AsyncActionFeedback.Success(app.getString(FeatureWorldToolsR.string.settings_parcel_admin_undo_terrain_requested)),
            feedbackEvents.last(),
        )
        // Selection remains intact after Undo
        val _ = composeRule.onNodeWithTag("parcel_selection_area_text").performScrollTo().assertTextContains("256 m²", substring = true)
    }

    @Test
    fun terrainSelectionRevertAndLargeAreaRequireConfirmation() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        val smallBounds = ParcelSelectionBounds(16f, 16f, 32f, 32f) // 256 m²
        val feedbackEvents = mutableListOf<AsyncActionFeedback>()
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = parcel)

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ParcelBoundsSelectorSection(
                    host = app.host,
                    parcel = parcel,
                    onFeedback = { feedbackEvents.add(it) },
                    initialSelection = smallBounds,
                )
            }
        }

        // Revert must trigger ConfirmDestructiveDialog even on <= 256 m²
        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_action_revert").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_apply_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_confirm_terrain_apply").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Expected Success feedback after confirming Revert, got $feedbackEvents",
            feedbackEvents.last() is AsyncActionFeedback.Success,
        )
        val _ = composeRule.onNodeWithTag("parcel_selection_area_text").performScrollTo().assertTextContains("256 m²", substring = true)
    }

    @Test
    fun terrainSelectionLargeAreaRequiresConfirmationForFlatten() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(owner = ownerId)
        val largeBounds = ParcelSelectionBounds(64f, 96f, 96f, 128f) // 1,024 m² > 256 m²
        val feedbackEvents = mutableListOf<AsyncActionFeedback>()
        configureSession(app.host.session, ConnectionState.CONNECTED, ownerId, parcel = parcel)

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ParcelBoundsSelectorSection(
                    host = app.host,
                    parcel = parcel,
                    onFeedback = { feedbackEvents.add(it) },
                    initialSelection = largeBounds,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("parcel_selection_terrain_apply_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_confirm_terrain_apply").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Expected Success feedback after confirming large-area Flatten, got $feedbackEvents",
            feedbackEvents.last() is AsyncActionFeedback.Success,
        )
        val _ = composeRule.onNodeWithTag("parcel_selection_area_text").performScrollTo().assertTextContains("1,024 m²", substring = true)
    }

    private fun assertParcelButtonTextNotClipped(
        label: String,
        node: SemanticsNodeInteraction,
    ) {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        val invoked = action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action on $label", invoked)
        assertTrue("Expected TextLayoutResult on $label", results.isNotEmpty())
        val layout = results.first()
        val lastLine = layout.lineCount - 1
        assertFalse(
            "Expected $label not to ellipsize or clip horizontally " +
                "(lines=${layout.lineCount}, size=${layout.size}, " +
                "lineRight=${layout.getLineRight(lastLine)}, " +
                "didOverflowHeight=${layout.didOverflowHeight}, " +
                "ellipsized=${layout.isLineEllipsized(lastLine)})",
            layout.isLineEllipsized(lastLine) ||
                layout.didOverflowHeight ||
                layout.getLineRight(lastLine) > layout.size.width.toFloat() + 0.5f,
        )
    }
}
