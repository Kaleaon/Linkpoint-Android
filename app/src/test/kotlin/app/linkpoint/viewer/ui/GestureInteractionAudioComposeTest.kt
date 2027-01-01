package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.MiniMapSpatialPin
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.MiniMapZoom
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Compose UI tests verifying that discrete gesture and keyboard activation flows
 * in chat, minimap, world map tiles, and radar each emit UI interaction audio exactly once.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class GestureInteractionAudioComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun chatMessageLongPressAndKeyActivationEachEmitButtonTapAudioOnce() {
        val played = mutableListOf<UiInteractionSound>()
        val raw = "Hello Linkpoint chat audio test"

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { played += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 480.dp)) {
                        LinkifiedMessageText(
                            messageId = "msg-audio-1",
                            rawText = raw,
                            onLinkClick = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        val textNode = composeRule.onNodeWithText(raw)
        val _ = textNode.performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), played)

        // Dismiss menu by pressing Escape or re-focusing and activating with Enter
        played.clear()
        val _ = textNode.requestFocus()
        composeRule.waitForIdle()
        val _ = textNode.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), played)
    }

    @Test
    fun minimapPinPipAndWalkTapsEachEmitButtonTapAudioOnce() {
        val played = mutableListOf<UiInteractionSound>()
        val selectedPins = mutableListOf<MiniMapSpatialPin>()
        val walkTargets = mutableListOf<Pair<Float, Float>>()

        val pin = MiniMapSpatialPin(
            id = UUID(0L, 99L),
            title = "Center Pin",
            x = 128f,
            y = 128f,
            z = 25f,
        )
        val pipAvatar = NearbyAvatar(
            id = UUID(0L, 42L),
            name = "Pip Resident",
            x = 180,
            y = 128,
            z = 25,
            distance = 52.0,
        )
        val selfPos = mutableStateOf(Vec3(128f, 128f, 25f))
        val yaw = mutableFloatStateOf(0f)
        val nearbyAvatarsState = mutableStateOf(listOf(pipAvatar))

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { played += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldMinimapOverlay(
                        state = MiniMapState(
                            visible = true,
                            zoom = MiniMapZoom.REGION_256M,
                            rotateWithCamera = false,
                            regionPins = listOf(pin),
                        ),
                        selfPosState = selfPos,
                        selfId = UUID(0L, 1L),
                        cameraYawRadState = yaw,
                        nearbyAvatarsState = nearbyAvatarsState,
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        onTapWalk = { x, y -> walkTargets += x to y },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                        onSelectPin = { selectedPins += it },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val canvas = composeRule.onNodeWithTag("minimap_canvas")
        // 1. Tap empty area to trigger tap-to-walk
        val _ = canvas.performTouchInput {
            click(Offset(x = width * 0.25f, y = height * 0.25f))
        }
        composeRule.waitForIdle()
        assertTrue("Expected walk tap callback to fire", walkTargets.isNotEmpty())
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), played)

        // 2. Tap center where the pin is located
        played.clear()
        val _ = canvas.performTouchInput { click(center) }
        composeRule.waitForIdle()
        assertEquals(1, selectedPins.size)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), played)

        // 3. Tap near right edge where avatar pip (180, 128) is located
        played.clear()
        val _ = canvas.performTouchInput {
            click(Offset(x = width * (180f / 256f), y = height * 0.5f))
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), played)
    }

    @Test
    fun worldMapTileTouchKeyboardAndSemanticsEachActivateOnceWithoutDoubleFiring() {
        val played = mutableListOf<UiInteractionSound>()
        val selectedTiles = mutableListOf<MapTapResult>()
        val online = mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { played += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(200.dp)) {
                        WorldMapTile(
                            spec = WorldMapTileSpec(
                                gx = 1000,
                                gy = 1000,
                                topLeftX = 0,
                                topLeftY = 0,
                                isCurrent = true,
                                block = null,
                                isOnline = online.value,
                                tileUrl = null,
                                tileRegionName = "Ahern",
                                resolvedAccess = 13,
                            ),
                            tileDp = 120.dp,
                            tileSizePx = 120f,
                            regionHandle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
                            regionGridX = 1000,
                            regionGridY = 1000,
                            worldZoomLevel = 1,
                            tileSpan = 1,
                            localTerrainTile = null,
                            onSelectTile = { selectedTiles += it },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val tile = composeRule.onNodeWithTag("map_tile_1000_1000")
        val _ = tile.performTouchInput { click(Offset(width * 0.25f, height * 0.25f)) }
        composeRule.waitForIdle()

        assertEquals(1, selectedTiles.size)
        val pointerTarget = selectedTiles.single() as MapTapResult.OnlineRegion
        assertEquals(64f, pointerTarget.localX, 1f)
        assertEquals(192f, pointerTarget.localY, 1f)
        assertEquals(
            "Tile pointer tap must emit BUTTON_TAP exactly once without double-firing",
            listOf(UiInteractionSound.BUTTON_TAP),
            played,
        )

        val _ = tile.requestFocus().assertIsFocused()
        for (key in listOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar)) {
            played.clear()
            selectedTiles.clear()
            val _ = tile.performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
            assertEquals("Keyboard activation $key selects exactly once", 1, selectedTiles.size)
            val selected = selectedTiles.single() as MapTapResult.OnlineRegion
            assertEquals(128f, selected.localX, 0f)
            assertEquals(128f, selected.localY, 0f)
            assertEquals(listOf(UiInteractionSound.BUTTON_TAP), played)
        }

        played.clear()
        selectedTiles.clear()
        val _ = tile.performClick()
        composeRule.waitForIdle()
        assertEquals(1, selectedTiles.size)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), played)

        composeRule.runOnIdle { online.value = false }
        val _ = tile.assertIsNotEnabled().assertHasNoClickAction()
    }

    @Test
    fun worldMapTileDoubleTapEnabledFiresOnlineAndOfflineWithoutDoubleAudio() {
        val played = mutableListOf<UiInteractionSound>()
        val selectedTiles = mutableListOf<MapTapResult>()
        val doubleTappedTiles = mutableListOf<MapTapResult>()
        val online = mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { played += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(200.dp)) {
                        WorldMapTile(
                            spec = WorldMapTileSpec(
                                gx = 1000,
                                gy = 1000,
                                topLeftX = 0,
                                topLeftY = 0,
                                isCurrent = false,
                                block = null,
                                isOnline = online.value,
                                tileUrl = null,
                                tileRegionName = if (online.value) "Ahern" else null,
                                resolvedAccess = if (online.value) 13 else null,
                            ),
                            tileDp = 120.dp,
                            tileSizePx = 120f,
                            regionHandle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
                            regionGridX = 1001,
                            regionGridY = 1001,
                            worldZoomLevel = 1,
                            tileSpan = 1,
                            localTerrainTile = null,
                            onSelectTile = { selectedTiles += it },
                            doubleTapTeleportEnabled = true,
                            onDoubleTapTile = { doubleTappedTiles += it },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val tile = composeRule.onNodeWithTag("map_tile_1000_1000")
        val _ = tile.performTouchInput { doubleClick(Offset(width * 0.25f, height * 0.25f)) }
        composeRule.waitForIdle()

        assertTrue("Double-tap must not fire single-tap selection callback", selectedTiles.isEmpty())
        assertEquals(1, doubleTappedTiles.size)
        val onlineTarget = doubleTappedTiles.single() as MapTapResult.OnlineRegion
        assertEquals("Ahern", onlineTarget.regionName)
        assertEquals(64f, onlineTarget.localX, 1f)
        assertEquals(192f, onlineTarget.localY, 1f)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), played)

        played.clear()
        doubleTappedTiles.clear()
        composeRule.runOnIdle { online.value = false }
        composeRule.waitForIdle()

        val _ = tile.performTouchInput { doubleClick(center) }
        composeRule.waitForIdle()

        assertTrue("Offline double-tap must not fire single-tap selection callback", selectedTiles.isEmpty())
        assertEquals(listOf(MapTapResult.OfflineWater(1000, 1000)), doubleTappedTiles)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), played)
    }

    @Test
    fun worldMapTileDoubleTapDisabledFallsBackToSingleTapSelection() {
        val selectedTiles = mutableListOf<MapTapResult>()
        val doubleTappedTiles = mutableListOf<MapTapResult>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(200.dp)) {
                    WorldMapTile(
                        spec = WorldMapTileSpec(
                            gx = 1000,
                            gy = 1000,
                            topLeftX = 0,
                            topLeftY = 0,
                            isCurrent = true,
                            block = null,
                            isOnline = true,
                            tileUrl = null,
                            tileRegionName = "Ahern",
                            resolvedAccess = 13,
                        ),
                        tileDp = 120.dp,
                        tileSizePx = 120f,
                        regionHandle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
                        regionGridX = 1000,
                        regionGridY = 1000,
                        worldZoomLevel = 1,
                        tileSpan = 1,
                        localTerrainTile = null,
                        onSelectTile = { selectedTiles += it },
                        doubleTapTeleportEnabled = false,
                        onDoubleTapTile = { doubleTappedTiles += it },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val tile = composeRule.onNodeWithTag("map_tile_1000_1000")
        val _ = tile.performTouchInput { doubleClick(center) }
        composeRule.waitForIdle()

        assertTrue("Double-tap callback must not fire when doubleTapTeleportEnabled is false", doubleTappedTiles.isEmpty())
        assertEquals("Two rapid taps must fall back to single-tap selection", 2, selectedTiles.size)
        assertTrue(selectedTiles.all { it is MapTapResult.OnlineRegion })
    }

    @Test
    fun radarCanvasTargetTapEmitsButtonTapAudioOnce() {
        val played = mutableListOf<UiInteractionSound>()
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val targetId = UUID(0L, 9901L)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(targetId, "Radar Audio Target", x = 128, y = 128, z = 25, distance = 1.0),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { played += it }) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(420.dp).height(840.dp)) {
                        RadarScreen(app.host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val radar = composeRule.onNodeWithTag("radar_canvas")
        val _ = radar.assertIsDisplayed()
        val _ = radar.performTouchInput { click(center) }
        composeRule.waitForIdle()

        assertEquals(
            "Radar canvas tap must emit BUTTON_TAP exactly once",
            listOf(UiInteractionSound.BUTTON_TAP),
            played,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        target: Any,
        fieldName: String,
        value: T,
    ) {
        val field = target.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(target) as MutableStateFlow<T>).value = value
    }
}
