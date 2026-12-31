package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.DecodedMapTile
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LandmarkCardComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun fakeMapTileLoader(tileBitmaps: Map<String, Bitmap>): MapTileLoader {
        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = if (url in tileBitmaps) {
                HttpResponse(200, byteArrayOf(1, 2, 3, 4))
            } else {
                HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }
        val firstBitmap = tileBitmaps.values.firstOrNull()
        return MapTileLoader(
            http = fakeHttp,
            ioDispatcher = Dispatchers.Unconfined,
            decodeDispatcher = Dispatchers.Unconfined,
            bitmapDecoder = { _, _ ->
                firstBitmap?.let { DecodedMapTile(it, it.allocationByteCount.toLong().coerceAtLeast(16L)) }
            },
        )
    }

    private fun createSyntheticMapTile(): Bitmap {
        val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(22, 46, 40))
        val roadPaint = Paint().apply {
            color = Color.rgb(74, 160, 142)
            strokeWidth = 6f
        }
        canvas.drawLine(0f, 64f, 128f, 64f, roadPaint)
        canvas.drawLine(64f, 0f, 64f, 128f, roadPaint)
        val plazaPaint = Paint().apply {
            color = Color.rgb(45, 212, 191)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(64f, 64f, 18f, plazaPaint)
        return bmp
    }

    @Test
    fun savedDestinationMatcherNormalizesRegionCaseAndCoordinates() {
        val destination = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25)
        val matching = TeleportHistoryEntry(
            regionName = "  ahern  ",
            regionHandle = 0L,
            x = 128.2f,
            y = 127.9f,
            z = 25.0f,
            timestampMs = 1_000L,
        )
        val differentCoords = TeleportHistoryEntry(
            regionName = "Ahern",
            regionHandle = 0L,
            x = 129f,
            y = 128f,
            z = 25f,
            timestampMs = 1_000L,
        )
        assertTrue(isLandmarkDestinationSaved(destination, listOf(matching)))
        assertFalse(isLandmarkDestinationSaved(destination, listOf(differentCoords)))
        assertFalse(isLandmarkDestinationSaved(destination, emptyList()))
    }

    @Test
    fun maturityRatingHelperMapsKnownSimAccessAndAvoidsInventingUnknown() {
        val general = MapBlockInfo(1000, 1000, "Ahern", access = 13, regionFlags = 0L, waterHeight = 20, agents = 18, mapImageId = UUID(0L, 0L))
        val moderate = MapBlockInfo(1001, 1000, "Caledon", access = 21, regionFlags = 0L, waterHeight = 20, agents = 7, mapImageId = UUID(0L, 0L))
        val adult = MapBlockInfo(1002, 1000, "Zindra", access = 42, regionFlags = 0L, waterHeight = 20, agents = 3, mapImageId = UUID(0L, 0L))
        val offline = MapBlockInfo(1003, 1000, "OfflineSim", access = 254, regionFlags = 0L, waterHeight = 20, agents = 0, mapImageId = UUID(0L, 0L))

        assertEquals(RegionRatingKind.GENERAL, landmarkMaturityRatingKind(general))
        assertEquals(RegionRatingKind.MODERATE, landmarkMaturityRatingKind(moderate))
        assertEquals(RegionRatingKind.ADULT, landmarkMaturityRatingKind(adult))
        assertNull(landmarkMaturityRatingKind(offline))
        assertNull(landmarkMaturityRatingKind(null))
    }

    @Test
    fun landmarkCardRendersCachedTileMetadataAndTouchTargets() {
        val destination = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25)
        val block = MapBlockInfo(
            x = 997,
            y = 1002,
            name = "Ahern",
            access = 13,
            regionFlags = 0L,
            waterHeight = 20,
            agents = 18,
            mapImageId = UUID(0L, 0L),
        )
        val mapServerUrl = "https://map.secondlife.com"
        val tileUrl = MapTiles.tileUrl(block.x, block.y, mapServerUrl)!!
        val loader = fakeMapTileLoader(mapOf(tileUrl to createSyntheticMapTile()))
        runBlocking {
            val _ = loader.loadBitmap(tileUrl)
        }

        var teleportClicks = 0
        var mapClicks = 0
        var saveClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LandmarkCard(
                    destination = destination,
                    onTeleport = { teleportClicks++ },
                    onViewOnMap = { mapClicks++ },
                    onSave = { saveClicks++ },
                    isConnected = true,
                    isSaved = false,
                    regionBlock = block,
                    mapServerUrl = mapServerUrl,
                    mapTileLoader = loader,
                )
            }
        }
        composeRule.waitForIdle()

        val previewBounds = composeRule.onNodeWithTag("landmark_card_preview_panel").getUnclippedBoundsInRoot()
        assertTrue("Expected 96dp preview panel width, got ${previewBounds.width}", previewBounds.width >= 95.dp && previewBounds.width <= 97.dp)
        assertTrue("Expected >= 128dp card preview height, got ${previewBounds.height}", previewBounds.height >= 127.dp)

        composeRule.onNodeWithTag("landmark_card_map_tile").assertIsDisplayed()
        composeRule.onNodeWithTag("landmark_card_maturity_badge").assertTextContains("General")
        composeRule.onNodeWithTag("landmark_card_metadata").assertTextContains("128, 128, 25", substring = true)
        composeRule.onNodeWithTag("landmark_card_metadata").assertTextContains("18 avatars", substring = true)

        val teleportBtn = composeRule.onNodeWithTag("landmark_card_teleport")
        val mapBtn = composeRule.onNodeWithTag("landmark_card_view_map")
        val saveBtn = composeRule.onNodeWithTag("landmark_card_save")
        teleportBtn.assertIsEnabled().assertHeightIsAtLeast(48.dp)
        mapBtn.assertIsEnabled().assertHeightIsAtLeast(48.dp)
        saveBtn.assertIsEnabled().assertHeightIsAtLeast(48.dp)

        teleportBtn.performClick()
        mapBtn.performClick()
        saveBtn.performClick()
        assertEquals(1, teleportClicks)
        assertEquals(1, mapClicks)
        assertEquals(1, saveClicks)
    }

    @Test
    fun landmarkCardFallbackPanelOfflineGuardAndDegradedMetadata() {
        val destination = SlurlDestination(region = "Caledon Oxbridge", x = 92, y = 184, z = 32)
        val moderateBlock = MapBlockInfo(
            x = 1010,
            y = 1020,
            name = "Caledon Oxbridge",
            access = 21,
            regionFlags = 0L,
            waterHeight = 20,
            agents = 7,
            mapImageId = UUID(0L, 0L),
        )
        var teleportClicks = 0
        var mapClicks = 0
        var regionBlockState by mutableStateOf<MapBlockInfo?>(moderateBlock)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LandmarkCard(
                    destination = destination,
                    onTeleport = { teleportClicks++ },
                    onViewOnMap = { mapClicks++ },
                    onSave = {},
                    isConnected = false,
                    isSaved = true,
                    regionBlock = regionBlockState,
                    mapServerUrl = null,
                    mapTileLoader = null,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("landmark_card_fallback_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("landmark_card_fallback_rating").assertTextContains("MODERATE")
        composeRule.onNodeWithTag("landmark_card_metadata").assertTextContains("92, 184, 32", substring = true)
        composeRule.onNodeWithTag("landmark_card_metadata").assertTextContains("7 avatars", substring = true)
        composeRule.onNodeWithTag("landmark_card_teleport").assertIsNotEnabled()
        composeRule.onNodeWithTag("landmark_card_view_map").assertIsEnabled().performClick()
        composeRule.onNodeWithTag("landmark_card_save").assertIsNotEnabled()
        composeRule.onNodeWithText("Saved").assertIsDisplayed()
        assertEquals(0, teleportClicks)
        assertEquals(1, mapClicks)

        // When region metadata is absent, degrade cleanly to coordinates only without inventing rating.
        regionBlockState = null
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("landmark_card_fallback_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("landmark_card_fallback_rating").assertDoesNotExist()
        composeRule.onNodeWithTag("landmark_card_metadata").assertTextContains("92, 184, 32", substring = true)
    }

    @Test
    fun savedStatePersistsAcrossTranscriptTabSwitchesAndRecomposition() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.clearRecentTeleportLocations()

        val destination = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25)
        val message = TranscriptMessage(
            id = 1L,
            senderId = UUID.randomUUID(),
            senderHeader = "Maya Chen",
            actionSenderName = "Maya Chen",
            bodyText = "Meet us at secondlife://Ahern/128/128/25",
            timestampMs = 1_700_000_000_000L,
            outgoing = false,
            isObject = false,
            isHistorical = false,
        )
        var activeTab by mutableIntStateOf(0)
        var savedLocations by mutableStateOf(host.recentTeleportLocations.value)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (activeTab == 0) {
                    TranscriptList(
                        messages = listOf(message),
                        emptyMessage = "Empty",
                        clipboardLabel = "Local",
                        rowTestTagPrefix = "local_row_",
                        isConnected = true,
                        savedLandmarks = savedLocations,
                        onSaveLandmark = { dest ->
                            host.saveLandmarkDestination(dest)
                            savedLocations = host.recentTeleportLocations.value
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    TranscriptList(
                        messages = emptyList(),
                        emptyMessage = "Other tab",
                        clipboardLabel = "IM",
                        rowTestTagPrefix = "im_row_",
                        isConnected = true,
                        savedLandmarks = savedLocations,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Save").assertIsDisplayed()
        composeRule.onNodeWithTag("landmark_card_save").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Saved").assertIsDisplayed()
        assertTrue(isLandmarkDestinationSaved(destination, host.recentTeleportLocations.value))

        // Switch away to another chat tab (disposing the original TranscriptList composition) and return.
        activeTab = 1
        composeRule.waitForIdle()
        activeTab = 0
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Saved").assertIsDisplayed()
        composeRule.onNodeWithTag("landmark_card_save").assertIsNotEnabled()
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun viewerHostTeleportToLocationGuardsDisconnectedSessions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        val stateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.DISCONNECTED

        val noticesBefore = host.session.notices.replayCache.size
        host.teleportToLocation("Ahern", 128f, 128f, 25f)
        assertEquals(ConnectionState.DISCONNECTED, host.session.state.value)
        assertEquals(noticesBefore, host.session.notices.replayCache.size)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun captureVisualPreviewWhenRequested() {
        val outputPath = System.getenv("LINKPOINT_CAPTURE_LANDMARK_SCREENSHOT_PATH") ?: return
        val ahern = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25)
        val caledon = SlurlDestination(region = "Caledon Oxbridge", x = 92, y = 184, z = 32)
        val ahernBlock = MapBlockInfo(997, 1002, "Ahern", access = 13, regionFlags = 0L, waterHeight = 20, agents = 18, mapImageId = UUID(0L, 0L))
        val caledonBlock = MapBlockInfo(1010, 1020, "Caledon Oxbridge", access = 21, regionFlags = 0L, waterHeight = 20, agents = 7, mapImageId = UUID(0L, 0L))
        val mapServerUrl = "https://map.secondlife.com"
        val ahernUrl = MapTiles.tileUrl(ahernBlock.x, ahernBlock.y, mapServerUrl)!!
        val loader = fakeMapTileLoader(mapOf(ahernUrl to createSyntheticMapTile()))
        runBlocking {
            val _ = loader.loadBitmap(ahernUrl)
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .testTag("landmark_card_preview_capture"),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    LandmarkCard(
                        destination = ahern,
                        onTeleport = {},
                        onViewOnMap = {},
                        onSave = {},
                        isConnected = true,
                        isSaved = false,
                        regionBlock = ahernBlock,
                        mapServerUrl = mapServerUrl,
                        mapTileLoader = loader,
                    )
                    LandmarkCard(
                        destination = caledon,
                        onTeleport = {},
                        onViewOnMap = {},
                        onSave = {},
                        isConnected = false,
                        isSaved = true,
                        regionBlock = caledonBlock,
                        mapServerUrl = null,
                        mapTileLoader = null,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("landmark_card_preview_capture").captureRoboImage(
            filePath = outputPath,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
        )
        val outFile = File(outputPath)
        assertTrue(outFile.exists() && outFile.length() > 0L)
    }

    @Test
    fun terminalLandmarkMaturityBadgeAlignsClipAndBorderShapeWithControlBorderAndHighContrastWidth() {
        val destination = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25)
        val regionBlock = MapBlockInfo(997, 1002, "Ahern", access = 13, regionFlags = 0L, waterHeight = 20, agents = 18, mapImageId = UUID(0L, 0L))
        var highContrast by mutableStateOf(false)
        var observedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = highContrast,
            ) {
                observedLook = LocalLinkpointLook.current
                LandmarkCard(
                    destination = destination,
                    onTeleport = {},
                    onViewOnMap = {},
                    onSave = {},
                    isConnected = true,
                    isSaved = false,
                    regionBlock = regionBlock,
                    mapServerUrl = null,
                    mapTileLoader = null,
                )
            }
        }
        composeRule.waitForIdle()

        val stdLook = requireNotNull(observedLook)
        val stdBadgeNode = composeRule.onNodeWithTag("landmark_card_maturity_badge").fetchSemanticsNode()
        val stdBorder = stdBadgeNode.observedBorders().single()
        val stdClips = stdBadgeNode.observedClipShapes()
        assertEquals(stdLook.controlBorder, stdBorder.color)
        assertEquals(stdLook.controlBorderWidth, stdBorder.width)
        assertEquals(stdLook.badgeShape, stdBorder.shape)
        assertTrue(
            "Expected landmark_card_maturity_badge clip shape to match look.badgeShape (${stdLook.badgeShape}), got $stdClips",
            stdClips.contains(stdLook.badgeShape),
        )

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()

        val hcLook = requireNotNull(observedLook)
        val hcBadgeNode = composeRule.onNodeWithTag("landmark_card_maturity_badge").fetchSemanticsNode()
        val hcBorder = hcBadgeNode.observedBorders().single()
        assertEquals(2.dp, hcLook.controlBorderWidth)
        assertEquals(hcLook.controlBorder, hcBorder.color)
        assertEquals(2.dp, hcBorder.width)
        assertEquals(hcLook.badgeShape, hcBorder.shape)
    }

    @Test
    fun terminalLandmarkCardDividerUsesPrimaryColorAndTwoDpHighContrastThicknessInHorizontalAndStackedLayouts() {
        val destination = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25)
        val regionBlock = MapBlockInfo(997, 1002, "Ahern", access = 13, regionFlags = 0L, waterHeight = 20, agents = 18, mapImageId = UUID(0L, 0L))
        val darkPalette = Palettes.ALL.first { !it.light }
        var highContrast by mutableStateOf(false)
        var stacked by mutableStateOf(false)
        var observedLook: ResolvedLook? = null
        var observedOutlineVariant: androidx.compose.ui.graphics.Color? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val activeDensity = if (stacked) {
                Density(density = baseDensity.density, fontScale = 1.6f)
            } else {
                Density(density = baseDensity.density, fontScale = 1.0f)
            }
            CompositionLocalProvider(LocalDensity provides activeDensity) {
                LinkpointTheme(
                    palette = darkPalette,
                    layout = LayoutPacks.TERMINAL,
                    highContrastOverride = highContrast,
                ) {
                    observedLook = LocalLinkpointLook.current
                    observedOutlineVariant = MaterialTheme.colorScheme.outlineVariant
                    Box(modifier = Modifier.width(if (stacked) 300.dp else 400.dp)) {
                        LandmarkCard(
                            destination = destination,
                            onTeleport = {},
                            onViewOnMap = {},
                            onSave = {},
                            isConnected = true,
                            isSaved = false,
                            regionBlock = regionBlock,
                            mapServerUrl = null,
                            mapTileLoader = null,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Horizontal layout, standard contrast: 1dp width, primary themed divider color (distinct from outlineVariant).
        val stdHorizontalLook = requireNotNull(observedLook)
        val stdHorizontalExpected = resolveThemedDividerStyle(look = stdHorizontalLook, highContrast = false)
        assertNotEquals(
            "Precondition: Terminal divider color must differ from outlineVariant",
            observedOutlineVariant,
            stdHorizontalExpected.color,
        )
        val stdHorizontalNode = composeRule.onNodeWithTag("landmark_card_divider")
        val stdHorizontalBounds = stdHorizontalNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 1dp horizontal divider width, got ${stdHorizontalBounds.width}",
            stdHorizontalBounds.width in 0.75.dp..1.25.dp,
        )
        assertEquals(
            stdHorizontalExpected.color,
            stdHorizontalNode.fetchSemanticsNode().observedBackgroundColors().single(),
        )

        // Horizontal layout, High Contrast: 2dp width and High Contrast verified divider color.
        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()

        val hcHorizontalLook = requireNotNull(observedLook)
        val hcHorizontalExpected = resolveThemedDividerStyle(look = hcHorizontalLook, highContrast = true)
        assertEquals(2.dp, hcHorizontalExpected.thickness)
        val hcHorizontalNode = composeRule.onNodeWithTag("landmark_card_divider")
        val hcHorizontalBounds = hcHorizontalNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 2dp High Contrast horizontal divider width, got ${hcHorizontalBounds.width}",
            hcHorizontalBounds.width in 1.75.dp..2.25.dp,
        )
        assertEquals(
            hcHorizontalExpected.color,
            hcHorizontalNode.fetchSemanticsNode().observedBackgroundColors().single(),
        )

        // Stacked layout (narrow width + 1.6x fontScale), High Contrast: 2dp height spanning full card width.
        composeRule.runOnUiThread { stacked = true }
        composeRule.waitForIdle()

        val hcStackedNode = composeRule.onNodeWithTag("landmark_card_divider")
        val hcStackedBounds = hcStackedNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected full-width stacked divider (> 200dp), got ${hcStackedBounds.width}",
            hcStackedBounds.width > 200.dp,
        )
        assertTrue(
            "Expected 2dp High Contrast stacked divider height, got ${hcStackedBounds.height}",
            hcStackedBounds.height in 1.75.dp..2.25.dp,
        )
        assertEquals(
            hcHorizontalExpected.color,
            hcStackedNode.fetchSemanticsNode().observedBackgroundColors().single(),
        )

        // Stacked layout, standard contrast: 1dp height and Terminal primary divider color.
        composeRule.runOnUiThread { highContrast = false }
        composeRule.waitForIdle()

        val stdStackedNode = composeRule.onNodeWithTag("landmark_card_divider")
        val stdStackedBounds = stdStackedNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 1dp stacked divider height, got ${stdStackedBounds.height}",
            stdStackedBounds.height in 0.75.dp..1.25.dp,
        )
        assertEquals(
            stdHorizontalExpected.color,
            stdStackedNode.fetchSemanticsNode().observedBackgroundColors().single(),
        )
    }
}
