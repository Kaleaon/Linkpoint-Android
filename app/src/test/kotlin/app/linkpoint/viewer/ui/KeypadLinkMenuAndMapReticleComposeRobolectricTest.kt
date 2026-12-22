package app.linkpoint.viewer.ui

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.linkpointFocusable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class KeypadLinkMenuAndMapReticleComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun linkifiedMessageTextOmitsKeypadTriggerWhenMessageHasNoLinks() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    LinkifiedMessageText(
                        messageId = "msg-no-links",
                        rawText = "Just a regular chat message with zero links.",
                        onLinkClick = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        composeRule.onNodeWithTag("chat_link_menu_trigger").assertDoesNotExist()
    }

    @Test
    fun linkifiedMessageTextSingleLinkKeypadMenuOpensAndCopiesUriAndMessage() {
        val slurl = "http://maps.secondlife.com/secondlife/Ahern/128/128/25"
        val raw = "Meet at $slurl soon!"
        var openedUri: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    LinkifiedMessageText(
                        messageId = "msg-single-link",
                        rawText = raw,
                        onLinkClick = { openedUri = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        val trigger = composeRule.onNodeWithTag("chat_link_menu_trigger")
        val _ = trigger.assertIsDisplayed()
        val triggerBounds = trigger.getUnclippedBoundsInRoot()
        assertTrue("Trigger width should be >= 48dp", triggerBounds.width >= 48.dp)
        assertTrue("Trigger height should be >= 48dp", triggerBounds.height >= 48.dp)

        // Open menu via focus + semantics click (D-pad Center / Enter equivalent)
        val _ = trigger.requestFocus()
        val _ = trigger.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_link_copy_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_open_link_action").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_copy_link_action").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_copy_message_action").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("chat_open_link_action")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(slurl, openedUri)

        // Re-open menu and copy link
        val _ = trigger.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_copy_link_action")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val clipboard = ApplicationProvider
            .getApplicationContext<android.content.Context>()
            .getSystemService(ClipboardManager::class.java)
        assertEquals(slurl, clipboard?.primaryClip?.getItemAt(0)?.text?.toString())

        // Re-open menu and copy full message
        val _ = trigger.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_copy_message_action")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(raw, clipboard?.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test
    fun linkifiedMessageTextMultipleLinksExposesOpenAndCopyForEachUri() {
        val firstUri = "http://maps.secondlife.com/secondlife/Ahern/128/128/25"
        val secondUri = "https://example.org/event"
        var openedUri: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    LinkifiedMessageText(
                        messageId = "msg-multi-link",
                        rawText = "Visit $firstUri or $secondUri",
                        onLinkClick = { openedUri = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("chat_link_menu_trigger")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_open_link_action_0").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_copy_link_action_0").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_open_link_action_1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_copy_link_action_1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_copy_message_action").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("chat_open_link_action_1")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(secondUri, openedUri)
    }

    @Test
    fun chatMessageActionSheetListsFocusableOpenAndCopyRowsForDetectedLinks() {
        val slurl = "http://maps.secondlife.com/secondlife/Ahern/128/128/25"
        val webUrl = "https://example.org/guide"
        var openedUri: String? = null
        var copiedUri: String? = null
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatMessageActionSheet(
                    target = ChatMessageActionTarget(
                        messageId = 42L,
                        senderId = UUID.randomUUID(),
                        senderName = "Alice Resident",
                        bodyText = "TP $slurl and read $webUrl",
                        isOutgoing = false,
                        isObject = false,
                        canBlock = true,
                        isMuted = false,
                        canSendIm = true,
                    ),
                    onDismiss = { dismissCount++ },
                    onOpenProfile = { _, _ -> },
                    onCopyMessage = {},
                    onToggleBlock = { _, _, _, _ -> },
                    onSendIm = { _, _ -> },
                    onOpenLink = { openedUri = it },
                    onCopyLink = { copiedUri = it },
                )
            }
        }

        val open0 = composeRule.onNodeWithTag("chat_message_action_open_link_0")
        val copy0 = composeRule.onNodeWithTag("chat_message_action_copy_link_0")
        val open1 = composeRule.onNodeWithTag("chat_message_action_open_link_1")
        val copy1 = composeRule.onNodeWithTag("chat_message_action_copy_link_1")

        val _ = open0.assertIsDisplayed()
        val _ = copy0.assertIsDisplayed()
        val _ = open1.assertIsDisplayed()
        val _ = copy1.assertIsDisplayed()
        assertTrue("Open link row must be >= 48dp tall", open0.getUnclippedBoundsInRoot().height >= 48.dp)
        assertTrue("Copy link row must be >= 48dp tall", copy0.getUnclippedBoundsInRoot().height >= 48.dp)

        val _ = open0.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(slurl, openedUri)
        assertEquals(1, dismissCount)

        val _ = copy1.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(webUrl, copiedUri)
        assertEquals(2, dismissCount)
    }

    @Test
    fun chatMessageActionSheetOmitsLinkRowsForMessagesWithoutLinks() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatMessageActionSheet(
                    target = ChatMessageActionTarget(
                        messageId = 43L,
                        senderId = UUID.randomUUID(),
                        senderName = "Bob Resident",
                        bodyText = "Plain message without URLs",
                        isOutgoing = false,
                        isObject = false,
                        canBlock = true,
                        isMuted = false,
                        canSendIm = false,
                    ),
                    onDismiss = {},
                    onOpenProfile = { _, _ -> },
                    onCopyMessage = {},
                    onToggleBlock = { _, _, _, _ -> },
                    onOpenLink = {},
                    onCopyLink = {},
                )
            }
        }

        composeRule.onNodeWithTag("chat_message_action_open_link_0").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_message_action_copy_link_0").assertDoesNotExist()
    }

    @Test
    fun worldMapKeyHandlerDoesNotTrapArrowsWhenInactiveAndDispatchesAllModalActionsWhenActive() {
        val events = mutableListOf<String>()

        fun dispatch(key: Key, type: KeyEventType = KeyEventType.KeyDown, active: Boolean): Boolean = MapScreenAccessibility.handleWorldMapKeyEvent(
            key = key,
            type = type,
            isNavigationActive = active,
            onActivateNavigation = { events += "activate" },
            onDeactivateNavigation = { events += "deactivate" },
            onPanNorth = { events += "north" },
            onPanSouth = { events += "south" },
            onPanEast = { events += "east" },
            onPanWest = { events += "west" },
            onZoomIn = { events += "zoom_in" },
            onZoomOut = { events += "zoom_out" },
            onSelectCenter = { events += "select" },
        )

        // Inactive: directional keys and Back/Escape must NOT be consumed (zero 4-way focus trap).
        assertFalse(dispatch(Key.DirectionUp, active = false))
        assertFalse(dispatch(Key.DirectionDown, active = false))
        assertFalse(dispatch(Key.DirectionLeft, active = false))
        assertFalse(dispatch(Key.DirectionRight, active = false))
        assertFalse(dispatch(Key.Back, active = false))
        assertFalse(dispatch(Key.Escape, active = false))
        assertTrue(events.isEmpty())

        // Inactive: Center / Enter activates modal navigation.
        assertTrue(dispatch(Key.DirectionCenter, active = false))
        assertTrue(dispatch(Key.Enter, active = false))
        assertEquals(listOf("activate", "activate"), events)
        events.clear()

        // KeyUp is never consumed.
        assertFalse(dispatch(Key.DirectionUp, type = KeyEventType.KeyUp, active = true))
        assertFalse(dispatch(Key.DirectionCenter, type = KeyEventType.KeyUp, active = true))
        assertTrue(events.isEmpty())

        // Active: arrows pan, zoom keys scale, Center/Enter selects, Back/Escape exits.
        assertTrue(dispatch(Key.DirectionUp, active = true))
        assertTrue(dispatch(Key.DirectionDown, active = true))
        assertTrue(dispatch(Key.DirectionRight, active = true))
        assertTrue(dispatch(Key.DirectionLeft, active = true))
        assertTrue(dispatch(Key.Plus, active = true))
        assertTrue(dispatch(Key.Minus, active = true))
        assertTrue(dispatch(Key.DirectionCenter, active = true))
        assertTrue(dispatch(Key.Back, active = true))
        assertTrue(dispatch(Key.Escape, active = true))
        assertEquals(
            listOf("north", "south", "east", "west", "zoom_in", "zoom_out", "select", "deactivate", "deactivate"),
            events,
        )
    }

    @Test
    fun worldMapModalReticlePansZoomsSelectsCenterRegionAndPhotoPinAndExitsViaKeypad() {
        val currentRegion = RegionInfo(
            name = "Ahern",
            access = 21,
            handle = MapTiles.regionHandle(1000, 1000),
        )
        val neighborBlock = MapBlockInfo(
            x = 1001,
            y = 1001,
            name = "Morris",
            access = 21,
            regionFlags = 0L,
            waterHeight = 20,
            agents = 3,
            mapImageId = UUID(0, 0),
        )
        val blocks = mapOf((1001 to 1001) to neighborBlock)
        val pinEntry = SnapshotJournalEntry(
            id = UUID.randomUUID(),
            contentUri = "content://test/shot.png",
            fileName = "shot.png",
            format = "PNG",
            is360Panorama = false,
            capturedAtEpochMs = 1_700_000_000_000L,
            regionName = "Morris",
            x = 128,
            y = 128,
            z = 25,
            gridX = 1001,
            gridY = 1001,
        )
        val photoPins = WorldMapPhotoMemoryLogic.groupByRegion(listOf(pinEntry))

        var latestViewport = WorldMapViewport(
            centerGridX = 1000.5f,
            centerGridY = 1000.5f,
            tileSizePx = WorldMapViewport.DEFAULT_TILE_SIZE_PX,
        )
        var zoomFactor = 1f
        var selectedTile: MapTapResult? = null
        var selectedPin: WorldMapPhotoMemoryPin? = null
        var showPhotoMemories by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var viewport by remember { mutableStateOf(latestViewport) }
                var canvasDirectlyFocused by remember { mutableStateOf(false) }
                var navActive by remember { mutableStateOf(false) }
                var scale by remember { mutableFloatStateOf(1f) }
                Column(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    ThemedButton(
                        onClick = {},
                        modifier = Modifier.testTag("neighbor_control"),
                    ) {
                        Text("Neighbor")
                    }
                    Box(
                        modifier = Modifier
                            .size(width = 320.dp, height = 320.dp)
                            .onFocusChanged { focusState ->
                                canvasDirectlyFocused = focusState.isFocused
                                if (!focusState.isFocused) {
                                    navActive = false
                                }
                            }
                            .linkpointFocusable()
                            .onKeyEvent { event ->
                                if (!canvasDirectlyFocused) return@onKeyEvent false
                                MapScreenAccessibility.handleWorldMapKeyEvent(
                                    key = event.key,
                                    type = event.type,
                                    isNavigationActive = navActive,
                                    onActivateNavigation = { navActive = true },
                                    onDeactivateNavigation = { navActive = false },
                                    onPanNorth = {
                                        viewport = viewport.panByRegions(0f, 1f)
                                        latestViewport = viewport
                                    },
                                    onPanSouth = {
                                        viewport = viewport.panByRegions(0f, -1f)
                                        latestViewport = viewport
                                    },
                                    onPanEast = {
                                        viewport = viewport.panByRegions(1f, 0f)
                                        latestViewport = viewport
                                    },
                                    onPanWest = {
                                        viewport = viewport.panByRegions(-1f, 0f)
                                        latestViewport = viewport
                                    },
                                    onZoomIn = {
                                        scale *= 1.25f
                                        zoomFactor = scale
                                    },
                                    onZoomOut = {
                                        scale *= 0.8f
                                        zoomFactor = scale
                                    },
                                    onSelectCenter = {
                                        selectWorldMapPoint(
                                            xPx = 160f,
                                            yPx = 160f,
                                            widthPx = 320f,
                                            heightPx = 320f,
                                            showPhotoMemories = showPhotoMemories,
                                            viewport = viewport,
                                            photoMemoryPins = photoPins,
                                            photoPinHitRadiusPx = 48f,
                                            blocks = blocks,
                                            currentRegion = currentRegion,
                                            onSelectPhotoPin = { selectedPin = it },
                                            onSelectTile = { selectedTile = it },
                                        )
                                    },
                                )
                            }
                            .testTag("world_map_canvas"),
                    ) {
                        if (navActive) {
                            WorldMapReticleOverlay(modifier = Modifier.align(Alignment.Center))
                        }
                    }
                }
            }
        }

        val canvas = composeRule.onNodeWithTag("world_map_canvas")
        val _ = canvas.requestFocus()
        composeRule.waitForIdle()

        // Before activation: reticle hidden, arrow key moves focus to neighbor_control without panning.
        composeRule.onNodeWithTag("world_map_reticle").assertDoesNotExist()
        val _ = canvas.performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("neighbor_control").assertIsFocused()
        assertEquals(1000.5f, latestViewport.centerGridY, 0.001f)

        // Return focus to canvas and activate navigation with Center key -> reticle appears.
        val _ = canvas.requestFocus()
        composeRule.waitForIdle()
        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_map_reticle").assertIsDisplayed()

        // Pan east + north to Morris (1001, 1001) and zoom in.
        val _ = canvas.performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionUp)
            pressKey(Key.Plus)
        }
        composeRule.waitForIdle()
        assertEquals(1001.5f, latestViewport.centerGridX, 0.001f)
        assertEquals(1001.5f, latestViewport.centerGridY, 0.001f)
        assertTrue("Zoom factor should increase", zoomFactor > 1f)

        // Select center region with Center key.
        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val tile = selectedTile as? MapTapResult.OnlineRegion
        assertNotNull("Expected OnlineRegion selection at center reticle", tile)
        assertEquals("Morris", tile?.regionName)

        // Enable photo memories and select center photo pin with Enter key.
        showPhotoMemories = true
        composeRule.waitForIdle()
        val _ = canvas.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertNotNull("Expected photo memory pin selection at center reticle", selectedPin)
        assertEquals("Morris", selectedPin?.regionName)

        // Exit navigation mode with Escape -> reticle hides.
        val _ = canvas.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_map_reticle").assertDoesNotExist()
    }

    @Test
    fun worldMapChildOverlayFocusDoesNotActivateModalNavigationOrTrapArrows() {
        var panCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var canvasDirectlyFocused by remember { mutableStateOf(false) }
                var navActive by remember { mutableStateOf(false) }
                Column(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    ThemedButton(
                        onClick = {},
                        modifier = Modifier.testTag("neighbor_control"),
                    ) {
                        Text("Neighbor")
                    }
                    Box(
                        modifier = Modifier
                            .size(width = 320.dp, height = 320.dp)
                            .onFocusChanged { focusState ->
                                canvasDirectlyFocused = focusState.isFocused
                                if (!focusState.isFocused) {
                                    navActive = false
                                }
                            }
                            .linkpointFocusable()
                            .onKeyEvent { event ->
                                if (!canvasDirectlyFocused) return@onKeyEvent false
                                MapScreenAccessibility.handleWorldMapKeyEvent(
                                    key = event.key,
                                    type = event.type,
                                    isNavigationActive = navActive,
                                    onActivateNavigation = { navActive = true },
                                    onDeactivateNavigation = { navActive = false },
                                    onPanNorth = { panCount++ },
                                    onPanSouth = { panCount++ },
                                    onPanEast = { panCount++ },
                                    onPanWest = { panCount++ },
                                    onZoomIn = {},
                                    onZoomOut = {},
                                    onSelectCenter = {},
                                )
                            }
                            .testTag("world_map_canvas"),
                    ) {
                        if (navActive) {
                            WorldMapReticleOverlay(modifier = Modifier.align(Alignment.Center))
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(48.dp)
                                .linkpointFocusable()
                                .testTag("map_child_overlay"),
                        )
                    }
                }
            }
        }

        val canvas = composeRule.onNodeWithTag("world_map_canvas")
        val childOverlay = composeRule.onNodeWithTag("map_child_overlay")

        // Key events sent while a focusable child overlay has focus must NOT activate modal navigation.
        val _ = childOverlay.requestFocus()
        composeRule.waitForIdle()
        val _ = childOverlay.assertIsFocused()
        val _ = childOverlay.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.Enter)
            pressKey(Key.Spacebar)
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_map_reticle").assertDoesNotExist()
        assertEquals(0, panCount)

        // Arrow up from child overlay is not trapped by the map canvas and can move focus out.
        val _ = childOverlay.performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("neighbor_control").assertIsFocused()

        // Moving focus from active canvas into child overlay deactivates modal navigation.
        val _ = canvas.requestFocus()
        composeRule.waitForIdle()
        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_map_reticle").assertIsDisplayed()

        val _ = childOverlay.requestFocus()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_map_reticle").assertDoesNotExist()
    }
}
