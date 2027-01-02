package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.scene.MiniMapSpatialPin
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldMinimapParcelInspectionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleForSaleParcel(): ParcelInfo = ParcelInfo(
        localId = 42,
        name = "Harbor Market Plaza",
        description = "Waterfront market square",
        areaSqm = 2048,
        ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
        maxPrims = 468,
        totalPrims = 120,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = ParcelFlags.FOR_SALE,
        salePrice = 4500,
    )

    @Test
    fun longPressShowsLoadingStateWithCoordsAndClickableActions() {
        var inspectedCoords: Pair<Float, Float>? = null
        var droppedPinCoords: Pair<Float, Float>? = null
        var teleportedCoords: Pair<Float, Float>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(412.dp, 844.dp)) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true),
                        selfPos = Vec3(128f, 128f, 25f),
                        selfId = null,
                        cameraYawRad = 0f,
                        nearbyAvatars = emptyList(),
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        rlvaCanShowNames = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { x, y -> teleportedCoords = x to y },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                        onLongPressDropPin = { x, y -> droppedPinCoords = x to y },
                        inspectedParcel = null,
                        inspectedParcelLoading = true,
                        onLongPressInspectParcel = { x, y -> inspectedCoords = x to y },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("minimap_canvas").performTouchInput { longClick() }
        composeRule.waitForIdle()

        assertNotNull("Long-press must trigger parcel inspection callback", inspectedCoords)
        val _ = composeRule.onNodeWithTag("minimap_long_press_callout").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("minimap_parcel_callout_title")
            .assertIsDisplayed()
            .assertTextContains("Loading parcel", substring = true)
        val _ = composeRule.onNodeWithTag("minimap_parcel_callout_metadata")
            .assertIsDisplayed()
            .assertTextContains("128, 128", substring = true)
        composeRule.onNodeWithTag("minimap_parcel_sale_badge").assertDoesNotExist()

        // Verify >= 48dp touch targets on all action chips and dismiss button.
        val _ = composeRule.onNodeWithTag("minimap_about_land_action")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("minimap_teleport_here_action")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("minimap_drop_pin_action")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("minimap_parcel_callout_dismiss_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Drop Pin Here is immediately clickable while loading.
        val _ = composeRule.onNodeWithTag("minimap_drop_pin_action").performClick()
        composeRule.waitForIdle()
        assertNotNull("Drop Pin Here must fire while loading", droppedPinCoords)
        composeRule.onNodeWithTag("minimap_long_press_callout").assertDoesNotExist()

        // Teleport Here is immediately clickable while loading.
        val _ = composeRule.onNodeWithTag("minimap_canvas").performTouchInput { longClick() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_teleport_here_action").performClick()
        composeRule.waitForIdle()
        assertNotNull("Teleport Here must fire while loading", teleportedCoords)
        composeRule.onNodeWithTag("minimap_long_press_callout").assertDoesNotExist()
    }

    @Test
    fun resolvedForSaleParcelDisplaysMetadataSaleBadgeAndOpensAboutLand() {
        val parcel = sampleForSaleParcel()
        var openedAboutLandParcel: ParcelInfo? = null
        var openedAboutLandCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(412.dp, 844.dp)) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true),
                        selfPos = Vec3(128f, 128f, 25f),
                        selfId = null,
                        cameraYawRad = 0f,
                        nearbyAvatars = emptyList(),
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        rlvaCanShowNames = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                        onLongPressDropPin = { _, _ -> },
                        inspectedParcel = parcel,
                        inspectedParcelLoading = false,
                        inspectedParcelOwnerName = "Aria Linden",
                        onLongPressInspectParcel = { _, _ -> },
                        onOpenAboutLandForInspectedParcel = { target ->
                            openedAboutLandCount++
                            openedAboutLandParcel = target
                        },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("minimap_canvas").performTouchInput { longClick() }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("minimap_parcel_callout_title")
            .assertIsDisplayed()
            .assertTextContains("Harbor Market Plaza")
        val _ = composeRule.onNodeWithTag("minimap_parcel_sale_badge")
            .assertIsDisplayed()
            .assertTextContains("For Sale · L$ 4,500")
        val _ = composeRule.onNodeWithTag("minimap_parcel_callout_metadata")
            .assertIsDisplayed()
            .assertTextContains("Aria Linden", substring = true)
            .assertTextContains("2,048 m²", substring = true)
            .assertTextContains("128, 128", substring = true)

        val _ = composeRule.onNodeWithTag("minimap_about_land_action").performClick()
        composeRule.waitForIdle()
        assertEquals(1, openedAboutLandCount)
        assertEquals(parcel, openedAboutLandParcel)
        composeRule.onNodeWithTag("minimap_long_press_callout").assertDoesNotExist()
    }

    @Test
    fun resolvedNotForSaleGroupOwnedParcelOmitsSaleBadgeAndShowsGroupFallback() {
        val groupParcel = sampleForSaleParcel().copy(
            name = "Guild Courtyard",
            salePrice = 0,
            parcelFlags = 0L,
            ownerIsGroup = true,
            isGroupOwned = true,
            areaSqm = 1024,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(412.dp, 844.dp)) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true),
                        selfPos = Vec3(128f, 128f, 25f),
                        selfId = null,
                        cameraYawRad = 0f,
                        nearbyAvatars = emptyList(),
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        rlvaCanShowNames = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                        inspectedParcel = groupParcel,
                        inspectedParcelLoading = false,
                        inspectedParcelOwnerName = null,
                        onLongPressInspectParcel = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("minimap_canvas").performTouchInput { longClick() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("minimap_parcel_sale_badge").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("minimap_parcel_callout_metadata")
            .assertIsDisplayed()
            .assertTextContains("Group-owned", substring = true)
            .assertTextContains("1,024 m²", substring = true)
    }

    @Test
    fun rlvaRestrictionsMaskCoordinatesAndOwnerNameInLoadingAndResolvedStates() {
        val parcel = sampleForSaleParcel()
        var isLoading by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(412.dp, 844.dp)) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true),
                        selfPos = Vec3(128f, 128f, 25f),
                        selfId = null,
                        cameraYawRad = 0f,
                        nearbyAvatars = emptyList(),
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = false,
                        rlvaCanShowNames = false,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                        onLongPressDropPin = { _, _ -> },
                        inspectedParcel = if (isLoading) null else parcel,
                        inspectedParcelLoading = isLoading,
                        inspectedParcelOwnerName = "Aria Linden",
                        onLongPressInspectParcel = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("minimap_canvas").performTouchInput { longClick() }
        composeRule.waitForIdle()

        // Loading state: preserves loading title while omitting metadata and sale badge.
        val _ = composeRule.onNodeWithTag("minimap_parcel_callout_title")
            .assertIsDisplayed()
            .assertTextContains("Loading parcel", substring = true)
        composeRule.onNodeWithTag("minimap_parcel_callout_metadata").assertDoesNotExist()
        composeRule.onNodeWithTag("minimap_parcel_sale_badge").assertDoesNotExist()

        // Resolved state: title masked to hidden-location label, owner masked to "A resident",
        // area/coordinates omitted, and sale badge hidden.
        composeRule.runOnUiThread { isLoading = false }
        composeRule.waitForIdle()

        val titleNode = composeRule.onNodeWithTag("minimap_parcel_callout_title").assertIsDisplayed()
        val titleText = titleNode.fetchSemanticsNode().config
            .getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
            .joinToString(" ") { it.text }
        assertTrue(
            "Parcel title must show hidden-location label when rlvaCanShowLocation is false",
            titleText.contains("Location Hidden"),
        )
        assertFalse(
            "Parcel name must not leak when rlvaCanShowLocation is false",
            titleText.contains("Harbor Market Plaza"),
        )
        composeRule.onNodeWithTag("minimap_parcel_sale_badge").assertDoesNotExist()

        val metadataNode = composeRule.onNodeWithTag("minimap_parcel_callout_metadata").assertIsDisplayed()
        val metadataText = metadataNode.fetchSemanticsNode().config
            .getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
            .joinToString(" ") { it.text }
        assertTrue("Owner name must be masked when rlvaCanShowNames is false", metadataText.contains("A resident"))
        assertFalse("Raw owner name must not leak when rlvaCanShowNames is false", metadataText.contains("Aria Linden"))
        assertFalse("Region coordinates must not leak when rlvaCanShowLocation is false", metadataText.contains("128, 128"))
        assertFalse("Parcel area must not leak when rlvaCanShowLocation is false", metadataText.contains("2,048"))
        assertFalse("Parcel area unit must not leak when rlvaCanShowLocation is false", metadataText.contains("m²"))
    }

    @Test
    fun dismissButtonAndCanvasTapClearLongPressCallout() {
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(412.dp, 844.dp)) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true),
                        selfPos = Vec3(128f, 128f, 25f),
                        selfId = null,
                        cameraYawRad = 0f,
                        nearbyAvatars = emptyList(),
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        rlvaCanShowNames = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                        inspectedParcel = sampleForSaleParcel(),
                        inspectedParcelLoading = false,
                        inspectedParcelOwnerName = "Aria Linden",
                        onLongPressInspectParcel = { _, _ -> },
                        onDismissInspectedParcel = { dismissCount++ },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("minimap_canvas").performTouchInput { longClick() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_long_press_callout").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("minimap_parcel_callout_dismiss_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("minimap_long_press_callout").assertDoesNotExist()
        assertEquals(1, dismissCount)

        // Long-press again, then tap the minimap canvas outside the card.
        val _ = composeRule.onNodeWithTag("minimap_canvas").performTouchInput { longClick() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_long_press_callout").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("minimap_canvas").performTouchInput { click() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("minimap_long_press_callout").assertDoesNotExist()
        assertEquals(2, dismissCount)
    }

    @Test
    fun parcelAdminScreenDisplaysInspectedAboutLandTargetWithoutMutatingActiveParcel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activeBefore = host.session.parcel.value
        val remoteParcel = sampleForSaleParcel()
        host.setAboutLandTargetParcel(remoteParcel)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_admin_screen").assertIsDisplayed()
        assertEquals(
            "Opening About Land for an inspected parcel must not mutate host.session.parcel",
            activeBefore,
            host.session.parcel.value,
        )
        assertNull("Session active parcel remains untouched", activeBefore)
    }

    @Test
    fun dpadCapturePanSoftLeftAndMenuOpenParcelCalloutAndActivateAllActionsWithoutTouch() {
        val softKeyHost = SoftKeyHost()
        val parcel = sampleForSaleParcel()
        var state by mutableStateOf(MiniMapState(visible = true, rotateWithCamera = false))
        var inspectedCoords: Pair<Float, Float>? = null
        var droppedPinCoords: Pair<Float, Float>? = null
        var teleportedCoords: Pair<Float, Float>? = null
        var openedAboutLandParcel: ParcelInfo? = null
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSoftKeyRegistry provides softKeyHost) {
                    Column(Modifier.size(320.dp, 533.dp)) {
                        WorldMinimapOverlay(
                            state = state,
                            selfPos = Vec3(128f, 128f, 25f),
                            selfId = null,
                            cameraYawRad = 0f,
                            nearbyAvatars = emptyList(),
                            rlvaCanShowMinimap = true,
                            rlvaCanShowLocation = true,
                            rlvaCanShowNames = true,
                            onTapWalk = { _, _ -> },
                            onLongPressTeleport = { x, y -> teleportedCoords = x to y },
                            onCycleZoom = {},
                            onToggleRotate = {},
                            onClose = {},
                            onPan = { px, py -> state = state.copy(panOffsetX = px, panOffsetY = py) },
                            onLongPressDropPin = { x, y -> droppedPinCoords = x to y },
                            inspectedParcel = parcel,
                            inspectedParcelLoading = false,
                            inspectedParcelOwnerName = "Aria Linden",
                            onLongPressInspectParcel = { x, y -> inspectedCoords = x to y },
                            onDismissInspectedParcel = { dismissCount++ },
                            onOpenAboutLandForInspectedParcel = { openedAboutLandParcel = it },
                        )
                        SoftKeyBar(applySystemBarPadding = false)
                    }
                }
            }
        }

        val canvas = composeRule.onNodeWithTag("minimap_canvas")
        val _ = canvas.requestFocus()
        composeRule.waitForIdle()

        // Enter D-pad capture and verify SoftKeyBar modal labels.
        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("Inspect")
        val _ = composeRule.onNodeWithTag("soft_key_center").assertTextEquals("Walk")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Back")

        // Pan east (+32m X) and north (+32m Y), then press SoftLeft to inspect panned parcel.
        val _ = canvas.performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionUp)
            pressKey(Key.SoftLeft)
        }
        composeRule.waitForIdle()

        assertEquals(160f to 160f, inspectedCoords)
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        val _ = composeRule.onNodeWithTag("minimap_long_press_callout").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("minimap_parcel_callout_metadata")
            .assertTextContains("160, 160", substring = true)
        val _ = composeRule.onNodeWithTag("minimap_about_land_action").assertIsFocused()

        // Activate About Land via keyboard without touch.
        val _ = composeRule.onNodeWithTag("minimap_about_land_action").performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(parcel, openedAboutLandParcel)
        composeRule.onNodeWithTag("minimap_long_press_callout").assertDoesNotExist()
        val _ = canvas.assertIsFocused()

        // Re-enter capture and open via Key.Menu, then trigger Shift-free Teleport Here via keypad.
        val _ = canvas.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.Menu)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_long_press_callout").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("minimap_teleport_here_action").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_teleport_here_action").performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(160f to 160f, teleportedCoords)
        composeRule.onNodeWithTag("minimap_long_press_callout").assertDoesNotExist()
        val _ = canvas.assertIsFocused()

        // Open again and activate Drop Pin Here via keypad.
        val _ = canvas.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.SoftLeft)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_drop_pin_action").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_drop_pin_action").performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(160f to 160f, droppedPinCoords)
        composeRule.onNodeWithTag("minimap_long_press_callout").assertDoesNotExist()
        val _ = canvas.assertIsFocused()

        // Open again and dismiss via dismiss button with keyboard, verifying focus restores to canvas.
        val _ = canvas.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.SoftLeft)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_parcel_callout_dismiss_button").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_parcel_callout_dismiss_button")
            .performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("minimap_long_press_callout").assertDoesNotExist()
        assertEquals(4, dismissCount)
        val _ = canvas.assertIsFocused()
    }

    @Test
    fun dpadCaptureCrosshairOpensSpatialPinAndUpdatesSoftKeyBar() {
        val softKeyHost = SoftKeyHost()
        val pin = MiniMapSpatialPin(
            id = UUID.fromString("44444444-4444-4444-4444-444444444444"),
            title = "Skybridge Overlook",
            x = 160f,
            y = 128f,
            z = 30f,
        )
        var state by mutableStateOf(
            MiniMapState(
                visible = true,
                rotateWithCamera = false,
                regionPins = listOf(pin),
            ),
        )
        var selectedPin: MiniMapSpatialPin? = null
        var walkCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSoftKeyRegistry provides softKeyHost) {
                    Column(Modifier.size(320.dp, 533.dp)) {
                        WorldMinimapOverlay(
                            state = state,
                            selfPos = Vec3(128f, 128f, 25f),
                            selfId = null,
                            cameraYawRad = 0f,
                            nearbyAvatars = emptyList(),
                            rlvaCanShowMinimap = true,
                            rlvaCanShowLocation = true,
                            rlvaCanShowNames = true,
                            onTapWalk = { _, _ -> walkCount++ },
                            onLongPressTeleport = { _, _ -> },
                            onCycleZoom = {},
                            onToggleRotate = {},
                            onClose = {},
                            onPan = { px, py -> state = state.copy(panOffsetX = px, panOffsetY = py) },
                            onSelectPin = { selectedPin = it },
                        )
                        SoftKeyBar(applySystemBarPadding = false)
                    }
                }
            }
        }

        val canvas = composeRule.onNodeWithTag("minimap_canvas")
        val _ = canvas.requestFocus()
        composeRule.waitForIdle()

        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("soft_key_center").assertTextEquals("Walk")

        // Pan east (+32m X -> 160, 128) onto the pin marker.
        val _ = canvas.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("soft_key_center").assertTextEquals("Open Pin")

        // Press Center to open the pin and exit capture.
        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        assertEquals(pin, selectedPin)
        assertEquals(0, walkCount)
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("")
        val _ = composeRule.onNodeWithTag("soft_key_center").assertTextEquals("")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("")
    }

    @Test
    fun dpadCapturePannedWalkShiftTeleportAndFallbackDirectTeleportWithoutInspectHandlers() {
        val softKeyHost = SoftKeyHost()
        var state by mutableStateOf(MiniMapState(visible = true, rotateWithCamera = false))
        val walkedCoords = mutableListOf<Pair<Float, Float>>()
        val teleportedCoords = mutableListOf<Pair<Float, Float>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSoftKeyRegistry provides softKeyHost) {
                    Column(Modifier.size(320.dp, 533.dp)) {
                        WorldMinimapOverlay(
                            state = state,
                            selfPos = Vec3(100f, 100f, 25f),
                            selfId = null,
                            cameraYawRad = 0f,
                            nearbyAvatars = emptyList(),
                            rlvaCanShowMinimap = true,
                            rlvaCanShowLocation = true,
                            rlvaCanShowNames = true,
                            onTapWalk = { x, y -> walkedCoords.add(x to y) },
                            onLongPressTeleport = { x, y -> teleportedCoords.add(x to y) },
                            onCycleZoom = {},
                            onToggleRotate = {},
                            onClose = {},
                            onPan = { px, py -> state = state.copy(panOffsetX = px, panOffsetY = py) },
                        )
                        SoftKeyBar(applySystemBarPadding = false)
                    }
                }
            }
        }

        val canvas = composeRule.onNodeWithTag("minimap_canvas")
        val _ = canvas.requestFocus()
        composeRule.waitForIdle()

        // Unpanned Center walks to REGION_CENTER_COORD fallback (128, 128).
        val _ = canvas.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.DirectionCenter)
        }
        composeRule.waitForIdle()
        assertEquals(listOf(128f to 128f), walkedCoords)

        // Pan east (+32m X -> 132, 100): Center walks to panned crosshair, Shift+Enter teleports there.
        val _ = canvas.performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionCenter)
            withKeyDown(Key.ShiftLeft) {
                pressKey(Key.Enter)
            }
        }
        composeRule.waitForIdle()
        assertEquals(listOf(128f to 128f, 132f to 100f), walkedCoords)
        assertEquals(listOf(132f to 100f), teleportedCoords)

        // With both onLongPressInspectParcel and onLongPressDropPin null, SoftLeft teleports directly
        // to the crosshair coordinates and exits capture.
        val _ = canvas.performKeyInput { pressKey(Key.SoftLeft) }
        composeRule.waitForIdle()
        assertEquals(listOf(132f to 100f, 132f to 100f), teleportedCoords)
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("")
    }

    @Test
    fun dpadCaptureBackClearsSoftKeysAndRlvaMasksCrosshairStateDescription() {
        val softKeyHost = SoftKeyHost()
        var state by mutableStateOf(MiniMapState(visible = true, rotateWithCamera = false))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSoftKeyRegistry provides softKeyHost) {
                    Column(Modifier.size(320.dp, 533.dp)) {
                        WorldMinimapOverlay(
                            state = state,
                            selfPos = Vec3(128f, 128f, 25f),
                            selfId = null,
                            cameraYawRad = 0f,
                            nearbyAvatars = emptyList(),
                            rlvaCanShowMinimap = true,
                            rlvaCanShowLocation = false,
                            rlvaCanShowNames = false,
                            onTapWalk = { _, _ -> },
                            onLongPressTeleport = { _, _ -> },
                            onCycleZoom = {},
                            onToggleRotate = {},
                            onClose = {},
                            onPan = { px, py -> state = state.copy(panOffsetX = px, panOffsetY = py) },
                        )
                        SoftKeyBar(applySystemBarPadding = false)
                    }
                }
            }
        }

        val canvas = composeRule.onNodeWithTag("minimap_canvas")
        val _ = canvas.requestFocus()
        composeRule.waitForIdle()

        val _ = canvas.performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()

        val stateDesc = canvas.fetchSemanticsNode().config
            .getOrElse(SemanticsProperties.StateDescription) { "" }
        assertFalse("RLVa must hide panned X coordinate from TalkBack state", stateDesc.contains("160"))
        assertFalse("RLVa must hide panned Y coordinate from TalkBack state", stateDesc.contains("128"))

        val _ = canvas.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("")
        val _ = composeRule.onNodeWithTag("soft_key_center").assertTextEquals("")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("")
    }
}
