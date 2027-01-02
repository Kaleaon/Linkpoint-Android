package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.tools.CardinalBearing
import app.linkpoint.core.tools.RouteGuidance
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.ui.components.ParcelAudioBarContent
import app.linkpoint.viewer.world.ExternalPresentationDisplay
import app.linkpoint.viewer.world.ExternalPresentationState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MultiLineContainerTileShapeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun estateTerrainPbrUnavailableNoteUsesTileShapeUnderM3Expressive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionField(session, "_state", ConnectionState.CONNECTED)
        setSessionField(
            session,
            "_region",
            RegionInfo(
                name = "Terrain Region",
                access = 13,
                handle = 1L,
                terrain = TerrainInfo(
                    detailTextureIds = listOf(
                        UUID.fromString("aaaaaaaa-1111-1111-1111-111111111111"),
                        UUID.fromString("bbbbbbbb-2222-2222-2222-222222222222"),
                        UUID.fromString("cccccccc-3333-3333-3333-333333333333"),
                        UUID.fromString("dddddddd-4444-4444-4444-444444444444"),
                    ),
                    startHeights = floatArrayOf(10f, 12f, 14f, 16f),
                    heightRanges = floatArrayOf(40f, 42f, 44f, 46f),
                ),
            ),
        )
        setSessionField(session, "_capabilities", emptyMap<String, String>())

        var tileShape: Shape? = null
        var badgeShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                val look = LocalLinkpointLook.current
                tileShape = look.tileShape
                badgeShape = look.badgeShape
                Column(
                    modifier = Modifier
                        .width(360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    EstateTerrainTabContent(
                        host = app.host,
                        isConnected = true,
                        canEdit = true,
                        disconnectedMsg = "Disconnected",
                        onStatus = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("estate_terrain_mode_pbr")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val expectedTile = requireNotNull(tileShape)
        val pillBadge = requireNotNull(badgeShape)
        assertEquals(RoundedCornerShape(999.dp), pillBadge)
        assertNotEquals(pillBadge, expectedTile)

        val noteNode = composeRule.onNodeWithTag("estate_terrain_pbr_unavailable_note", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val appliedShapes = collectNodeShapes(noteNode.layoutInfo)
        assertTrue(
            "estate_terrain_pbr_unavailable_note must use tileShape ($expectedTile), found $appliedShapes",
            appliedShapes.contains(expectedTile),
        )
        assertFalse(
            "estate_terrain_pbr_unavailable_note must not use pill badgeShape ($pillBadge), found $appliedShapes",
            appliedShapes.contains(pillBadge),
        )
    }

    @Test
    fun parcelAudioBarAlertBannerUsesTileShapeUnderM3Expressive() {
        var tileShape: Shape? = null
        var badgeShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                val look = LocalLinkpointLook.current
                tileShape = look.tileShape
                badgeShape = look.badgeShape
                Box(modifier = Modifier.width(320.dp)) {
                    ParcelAudioBarContent(
                        audioState = ParcelAudioState(
                            activeMusicUrl = "https://radio.example.com/live",
                            music = StreamStatus.ERROR,
                            musicMessage = "Parcel music stream is currently unreachable; retrying shortly.",
                        ),
                        audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f),
                        compact = false,
                        onPrimaryAction = {},
                        onToggleMusicMute = {},
                        onVolumeChange = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expectedTile = requireNotNull(tileShape)
        val pillBadge = requireNotNull(badgeShape)
        assertEquals(RoundedCornerShape(999.dp), pillBadge)
        assertNotEquals(pillBadge, expectedTile)

        val alertNode = composeRule.onNodeWithTag("parcel_audio_bar_alert", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val appliedShapes = collectNodeShapes(alertNode.layoutInfo)
        assertTrue(
            "parcel_audio_bar_alert must use tileShape ($expectedTile), found $appliedShapes",
            appliedShapes.contains(expectedTile),
        )
        assertFalse(
            "parcel_audio_bar_alert must not use pill badgeShape ($pillBadge), found $appliedShapes",
            appliedShapes.contains(pillBadge),
        )
    }

    @Test
    fun worldMapTileBadgeUsesTileShapeWhileInnerStatusPillKeepsChipShapeUnderM3Expressive() {
        var tileShape: Shape? = null
        var chipShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                val look = LocalLinkpointLook.current
                val mapPalette = LocalLinkpoint.current.mapCartographicPalette(highContrast = false)
                tileShape = look.tileShape
                chipShape = look.chipShape
                Box(modifier = Modifier.size(160.dp)) {
                    WorldMapTileBadges(
                        gx = 1000,
                        gy = 1000,
                        tileRegionName = "Ahern",
                        isOnline = true,
                        resolvedAccess = 13,
                        block = null,
                        tileSizePx = 160f,
                        mapPalette = mapPalette,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expectedTile = requireNotNull(tileShape)
        val pillChip = requireNotNull(chipShape)
        assertEquals(RoundedCornerShape(999.dp), pillChip)
        assertNotEquals(pillChip, expectedTile)

        val outerBadgeNode = composeRule.onNodeWithTag("map_tile_badge_1000_1000", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val outerShapes = collectNodeShapes(outerBadgeNode.layoutInfo)
        assertTrue(
            "map_tile_badge outer container must use tileShape ($expectedTile), found $outerShapes",
            outerShapes.contains(expectedTile),
        )
        assertFalse(
            "map_tile_badge outer container must not use pill chipShape ($pillChip), found $outerShapes",
            outerShapes.contains(pillChip),
        )

        val innerStatusNode = composeRule.onNodeWithTag("map_tile_status_1000_1000", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val innerShapes = collectNodeShapes(innerStatusNode.layoutInfo)
        assertTrue(
            "map_tile_status inner single-line pill must retain chipShape ($pillChip), found $innerShapes",
            innerShapes.contains(pillChip),
        )
    }

    @Test
    fun worldMapMiniStatusChipUsesTileShapeWhenMultiRowAndAlignsBorderUnderM3Expressive() {
        val drawDist = MutableStateFlow(128f)
        val nearby = MutableStateFlow<List<NearbyAvatar>>(emptyList())
        var tileStatus by mutableStateOf(WorldMapTileStatus.LIVE)
        var routeGuidance by mutableStateOf<RouteGuidance?>(null)
        var tileShape: Shape? = null
        var chipShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrastOverride = true,
            ) {
                val look = LocalLinkpointLook.current
                tileShape = look.tileShape
                chipShape = look.chipShape
                WorldMapMiniStatusChip(
                    drawDistanceMetersFlow = drawDist,
                    nearbyFlow = nearby,
                    tileStatus = tileStatus,
                    routeGuidance = routeGuidance,
                )
            }
        }
        composeRule.waitForIdle()

        val expectedTile = requireNotNull(tileShape)
        val pillChip = requireNotNull(chipShape)
        assertEquals(RoundedCornerShape(999.dp), pillChip)
        assertNotEquals(pillChip, expectedTile)

        // Single-row LIVE state keeps pill chipShape.
        val liveNode = composeRule.onNodeWithTag("map_mini_status_chip", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val liveShapes = collectNodeShapes(liveNode.layoutInfo)
        assertTrue(
            "Single-row map_mini_status_chip must use chipShape ($pillChip), found $liveShapes",
            liveShapes.contains(pillChip),
        )

        // Two-row CDN_UNREACHABLE state switches to tileShape and aligns its border with tileShape.
        composeRule.runOnUiThread { tileStatus = WorldMapTileStatus.CDN_UNREACHABLE }
        composeRule.waitForIdle()
        val unavailableNode = composeRule.onNodeWithTag("map_mini_status_chip", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val unavailableShapes = collectNodeShapes(unavailableNode.layoutInfo)
        assertTrue(
            "CDN_UNREACHABLE map_mini_status_chip must use tileShape ($expectedTile), found $unavailableShapes",
            unavailableShapes.contains(expectedTile),
        )
        assertFalse(
            "CDN_UNREACHABLE map_mini_status_chip must not use pill chipShape ($pillChip), found $unavailableShapes",
            unavailableShapes.contains(pillChip),
        )
        val unavailableBorders = unavailableNode.observedBorders()
        assertTrue("CDN_UNREACHABLE map_mini_status_chip must render a border in high-contrast mode", unavailableBorders.isNotEmpty())
        unavailableBorders.forEach { border ->
            assertEquals(
                "CDN_UNREACHABLE border must stay aligned with tileShape",
                expectedTile,
                border.shape,
            )
        }

        // Two-row route guidance state also uses tileShape.
        composeRule.runOnUiThread {
            tileStatus = WorldMapTileStatus.LIVE
            routeGuidance = RouteGuidance(
                nextRegionName = "Morris",
                nextGridX = 1001,
                nextGridY = 1000,
                bearing = CardinalBearing.EAST,
                remainingCrossings = 2,
                remainingDistanceMeters = 512,
            )
        }
        composeRule.waitForIdle()
        val guidanceNode = composeRule.onNodeWithTag("map_mini_status_chip", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val guidanceShapes = collectNodeShapes(guidanceNode.layoutInfo)
        assertTrue(
            "Route-guidance map_mini_status_chip must use tileShape ($expectedTile), found $guidanceShapes",
            guidanceShapes.contains(expectedTile),
        )
        assertFalse(
            "Route-guidance map_mini_status_chip must not use pill chipShape ($pillChip), found $guidanceShapes",
            guidanceShapes.contains(pillChip),
        )
    }

    @Test
    fun bomLayerRowUsesTileShapeWhileInnerOrderBadgeKeepsBadgeShapeUnderM3Expressive() {
        val layer1Id = UUID.fromString("aaaaaaaa-1111-1111-1111-111111111111")
        val layer2Id = UUID.fromString("bbbbbbbb-2222-2222-2222-222222222222")
        val stack = WearableSlotStack(
            wearableType = WearableType.SHIRT,
            layers = listOf(
                WornWearable(wearableType = WearableType.SHIRT, itemId = layer1Id, name = "Base Tee"),
                WornWearable(wearableType = WearableType.SHIRT, itemId = layer2Id, name = "Jacket Overlay"),
            ),
            allowsStacking = true,
            targetBakeLabels = listOf("Upper Body"),
        )
        var tileShape: Shape? = null
        var badgeShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                val look = LocalLinkpointLook.current
                tileShape = look.tileShape
                badgeShape = look.badgeShape
                Box(modifier = Modifier.width(360.dp)) {
                    WearableSlotStackCard(
                        stack = stack,
                        onAddLayer = {},
                        onClearSlot = {},
                        onMoveLayer = { _, _ -> },
                        onRemoveLayer = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expectedTile = requireNotNull(tileShape)
        val pillBadge = requireNotNull(badgeShape)
        assertEquals(RoundedCornerShape(999.dp), pillBadge)
        assertNotEquals(pillBadge, expectedTile)

        val rowNode = composeRule.onNodeWithTag("bom_layer_row_$layer1Id", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val rowShapes = collectNodeShapes(rowNode.layoutInfo)
        assertTrue(
            "BoM layer row must inherit tileShape ($expectedTile), found $rowShapes",
            rowShapes.contains(expectedTile),
        )
        assertFalse(
            "BoM layer row must not apply pill badgeShape ($pillBadge), found $rowShapes",
            rowShapes.contains(pillBadge),
        )

        // Inner single-line order badge ("#1 Base") retains ThemedSurfaceRole.BADGE -> badgeShape.
        val orderTextNode = composeRule.onNodeWithText("#1 Base", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val orderBadgeShapes = collectAncestorShapesUntil(orderTextNode.layoutInfo, stopAt = rowNode.layoutInfo)
        assertTrue(
            "BoM inner order badge must retain badgeShape ($pillBadge), found $orderBadgeShapes",
            orderBadgeShapes.contains(pillBadge),
        )
    }

    @Test
    fun touchCockpitHudToggleUsesTileShapeWhenExpandedAndChipShapeWhenCompactUnderM3Expressive() {
        var containerHeight by mutableStateOf(720.dp)
        var fontScale by mutableStateOf(1.3f)
        var tileShape: Shape? = null
        var chipShape: Shape? = null
        var screenPadding: Dp? = null
        val cameraRig = CameraRig()
        val presentationState = ExternalPresentationState(
            availableDisplays = listOf(
                ExternalPresentationDisplay(
                    displayId = 3,
                    name = "AR Glasses",
                    widthPx = 1920,
                    heightPx = 1080,
                    refreshRateHz = 60f,
                ),
            ),
            theaterModeEnabled = true,
            activeDisplayId = 3,
            activeDisplayName = "AR Glasses",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            showWornHudsOnExternalDisplay = false,
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    compactDensityEnabled = true,
                    highContrastOverride = true,
                ) {
                    val look = LocalLinkpointLook.current
                    tileShape = look.tileShape
                    chipShape = look.chipShape
                    screenPadding = LocalLinkpointDensity.current.screenPadding
                    Box(modifier = Modifier.size(width = 216.dp, height = containerHeight)) {
                        WorldTouchCockpit(
                            presentationState = presentationState,
                            cameraRig = cameraRig,
                            bodyYawRadiansProvider = { 0f },
                            onToggleShowWornHuds = {},
                            onExitTheaterMode = {},
                            chatContent = { Text("Chat") },
                            radarContent = { Text("Radar") },
                            inventoryContent = { Text("Inventory") },
                            phototoolsContent = { Text("Phototools") },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expectedTile = requireNotNull(tileShape)
        val pillChip = requireNotNull(chipShape)
        val horizontalPad = requireNotNull(screenPadding)
        assertEquals(RoundedCornerShape(999.dp), pillChip)
        assertNotEquals(pillChip, expectedTile)

        // Expanded (compactHeight = false) at 1.3x and 1.5x font scale uses tileShape across surface, clip, and border.
        listOf(1.3f, 1.5f).forEach { scale ->
            composeRule.runOnIdle {
                containerHeight = 720.dp
                fontScale = scale
            }
            composeRule.waitForIdle()

            val expandedInteraction = composeRule.onNodeWithTag("world_touch_cockpit_hud_toggle", useUnmergedTree = true)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val expandedNode = expandedInteraction.fetchSemanticsNode()
            val expandedShapes = collectNodeShapes(expandedNode.layoutInfo)
            assertTrue(
                "Expanded hudToggleSlot must use tileShape ($expectedTile) at ${scale}x, found $expandedShapes",
                expandedShapes.contains(expectedTile),
            )
            assertFalse(
                "Expanded hudToggleSlot must not use pill chipShape ($pillChip) at ${scale}x, found $expandedShapes",
                expandedShapes.contains(pillChip),
            )
            val expandedClips = expandedNode.observedClipShapes()
            assertTrue(
                "Expanded hudToggleSlot clip must use tileShape ($expectedTile) at ${scale}x, found $expandedClips",
                expandedClips.isNotEmpty() && expandedClips.all { it == expectedTile },
            )
            val expandedBorders = expandedNode.observedBorders()
            assertTrue("Expanded hudToggleSlot must render a border in high-contrast mode", expandedBorders.isNotEmpty())
            expandedBorders.forEach { border ->
                assertEquals(
                    "Expanded hudToggleSlot border must stay aligned with tileShape at ${scale}x",
                    expectedTile,
                    border.shape,
                )
            }

            val toggleBounds = expandedInteraction.getUnclippedBoundsInRoot()
            val textNodes = collectTextDescendants(expandedNode)
            assertTrue(
                "Expanded hudToggleSlot must render two-line text content at ${scale}x, found ${textNodes.size}",
                textNodes.size >= 2,
            )
            val densityForBounds = composeRule.density
            textNodes.forEach { textNode ->
                val textBounds = with(densityForBounds) {
                    val rect = textNode.boundsInRoot
                    Triple(rect.left.toDp(), rect.right.toDp(), textNode.config[SemanticsProperties.Text].joinToString())
                }
                assertTrue(
                    "Expanded hudToggleSlot text '${textBounds.third}' left (${textBounds.first}) must fit inside padding (${toggleBounds.left + horizontalPad}) at ${scale}x",
                    textBounds.first >= toggleBounds.left + horizontalPad - 1.dp,
                )
                assertTrue(
                    "Expanded hudToggleSlot text '${textBounds.third}' right (${textBounds.second}) must fit inside padding (${toggleBounds.right - horizontalPad}) at ${scale}x",
                    textBounds.second <= toggleBounds.right - horizontalPad + 1.dp,
                )
            }
        }

        // Compact (compactHeight = true) retains pill chipShape across surface, clip, and border.
        composeRule.runOnIdle {
            containerHeight = 320.dp
            fontScale = 1.0f
        }
        composeRule.waitForIdle()

        val compactInteraction = composeRule.onNodeWithTag("world_touch_cockpit_hud_toggle", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val compactNode = compactInteraction.fetchSemanticsNode()
        val compactShapes = collectNodeShapes(compactNode.layoutInfo)
        assertTrue(
            "Compact hudToggleSlot must retain chipShape ($pillChip), found $compactShapes",
            compactShapes.contains(pillChip),
        )
        assertFalse(
            "Compact hudToggleSlot must not use tileShape ($expectedTile), found $compactShapes",
            compactShapes.contains(expectedTile),
        )
        val compactClips = compactNode.observedClipShapes()
        assertTrue(
            "Compact hudToggleSlot clip must use chipShape ($pillChip), found $compactClips",
            compactClips.isNotEmpty() && compactClips.all { it == pillChip },
        )
        val compactBorders = compactNode.observedBorders()
        assertTrue("Compact hudToggleSlot must render a border in high-contrast mode", compactBorders.isNotEmpty())
        compactBorders.forEach { border ->
            assertEquals(
                "Compact hudToggleSlot border must stay aligned with chipShape",
                pillChip,
                border.shape,
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionField(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun collectTextDescendants(root: SemanticsNode): List<SemanticsNode> = buildList {
        fun visit(node: SemanticsNode) {
            if (SemanticsProperties.Text in node.config) {
                add(node)
            }
            node.children.forEach(::visit)
        }
        visit(root)
    }

    private fun collectAncestorShapesUntil(start: LayoutInfo, stopAt: LayoutInfo): List<Shape> = buildList {
        var current: LayoutInfo? = start
        while (current != null && current != stopAt) {
            addAll(collectNodeShapes(current))
            current = current.parentInfo
        }
    }

    private fun collectNodeShapes(layoutInfo: LayoutInfo): List<Shape> = buildList {
        layoutInfo.getModifierInfo().forEach { info ->
            val mod = info.modifier
            var clazz: Class<*>? = mod.javaClass
            while (clazz != null && clazz != Any::class.java) {
                clazz.declaredFields
                    .filter { field -> field.name == "shape" && Shape::class.java.isAssignableFrom(field.type) }
                    .forEach { field ->
                        field.isAccessible = true
                        (field.get(mod) as? Shape)?.let(::add)
                    }
                clazz = clazz.superclass
            }
        }
    }
}
