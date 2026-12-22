package app.linkpoint.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.MapScreenAccessibility
import app.linkpoint.viewer.ui.MapTapResult
import app.linkpoint.viewer.ui.WorldMapReticleOverlay
import app.linkpoint.viewer.ui.WorldMapViewport
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.selectWorldMapPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class KeypadLinkAndMapReticleInstrumentationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun keypadLinkTriggerOpensMenuAndActivatesLinkWithoutTouch() {
        val targetSlurl = "http://maps.secondlife.com/secondlife/Ahern/128/128/25"
        var openedUri: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    LinkifiedMessageText(
                        messageId = "inst-link-1",
                        rawText = "Teleport: $targetSlurl",
                        onLinkClick = { openedUri = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        val trigger = composeRule.onNodeWithTag("chat_link_menu_trigger")
        val _ = trigger.assertIsDisplayed()
        val _ = trigger.requestFocus()
        val _ = trigger.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_open_link_action")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(targetSlurl, openedUri)
    }

    @Test
    fun modalWorldMapReticlePansSelectsAndExitsWithoutTouch() {
        val currentRegion = RegionInfo(
            name = "Ahern",
            access = 21,
            handle = MapTiles.regionHandle(1000, 1000),
        )
        val eastBlock = MapBlockInfo(
            x = 1001,
            y = 1000,
            name = "Morris",
            access = 21,
            regionFlags = 0L,
            waterHeight = 20,
            agents = 1,
            mapImageId = UUID(0, 0),
        )
        val blocks = mapOf((1001 to 1000) to eastBlock)
        var selectedTile: MapTapResult? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var viewport by remember {
                    mutableStateOf(
                        WorldMapViewport(
                            centerGridX = 1000.5f,
                            centerGridY = 1000.5f,
                            tileSizePx = WorldMapViewport.DEFAULT_TILE_SIZE_PX,
                        ),
                    )
                }
                var navActive by remember { mutableStateOf(false) }

                Box(
                    modifier = Modifier
                        .size(width = 320.dp, height = 320.dp)
                        .linkpointFocusable()
                        .onKeyEvent { event ->
                            MapScreenAccessibility.handleWorldMapKeyEvent(
                                key = event.key,
                                type = event.type,
                                isNavigationActive = navActive,
                                onActivateNavigation = { navActive = true },
                                onDeactivateNavigation = { navActive = false },
                                onPanNorth = { viewport = viewport.panByRegions(0f, 1f) },
                                onPanSouth = { viewport = viewport.panByRegions(0f, -1f) },
                                onPanEast = { viewport = viewport.panByRegions(1f, 0f) },
                                onPanWest = { viewport = viewport.panByRegions(-1f, 0f) },
                                onZoomIn = {},
                                onZoomOut = {},
                                onSelectCenter = {
                                    selectWorldMapPoint(
                                        xPx = 160f,
                                        yPx = 160f,
                                        widthPx = 320f,
                                        heightPx = 320f,
                                        showPhotoMemories = false,
                                        viewport = viewport,
                                        photoMemoryPins = emptyList(),
                                        photoPinHitRadiusPx = 48f,
                                        blocks = blocks,
                                        currentRegion = currentRegion,
                                        onSelectPhotoPin = {},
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

        val canvas = composeRule.onNodeWithTag("world_map_canvas")
        val _ = canvas.requestFocus()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_map_reticle").assertDoesNotExist()
        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_map_reticle").assertIsDisplayed()

        val _ = canvas.performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionCenter)
        }
        composeRule.waitForIdle()

        val hit = selectedTile as? MapTapResult.OnlineRegion
        assertNotNull("Expected Morris region selection", hit)
        assertEquals("Morris", hit?.regionName)

        val _ = canvas.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_map_reticle").assertDoesNotExist()
    }
}
