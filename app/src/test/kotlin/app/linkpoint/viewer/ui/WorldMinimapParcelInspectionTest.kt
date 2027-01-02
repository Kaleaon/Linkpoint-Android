package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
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
}
