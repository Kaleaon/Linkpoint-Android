package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.SharedSpatialPinEntry
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.viewer.PendingSpatialPinImport
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpatialPinUiRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun projectedWorldLabelOverlayExposesSpatialPinTouchTargetAndLeavesNonPinLabelsNonInteractive() {
        val pinId = UUID.fromString("aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb")
        var selectedPinId: UUID? = null
        val labels = listOf(
            ProjectedWorldLabel(
                localId = 1L,
                kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                text = "Alice Resident",
                screenX = 120f,
                screenY = 140f,
                distanceMeters = 8f,
            ),
            ProjectedWorldLabel(
                localId = 2L,
                kind = ProjectedWorldLabelKind.HOVER_TEXT,
                text = "Vendor Sign",
                screenX = 200f,
                screenY = 220f,
                distanceMeters = 10f,
            ),
            ProjectedWorldLabel(
                localId = 0L,
                kind = ProjectedWorldLabelKind.SPATIAL_PIN,
                text = "Sunset Photo Spot",
                secondaryText = "18m",
                screenX = 300f,
                screenY = 360f,
                distanceMeters = 18f,
                pinId = pinId,
                pinCategory = SpatialPinCategory.PHOTO_SPOT,
                pinColorArgb = SpatialPinColor.CYAN.argb,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(412.dp, 844.dp)) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = MutableStateFlow(labels),
                        visible = true,
                        allowAvatarNames = true,
                        onSelectSpatialPin = { selectedPinId = it },
                    )
                }
            }
        }

        val pinBadge = composeRule.onNodeWithTag("world_spatial_pin_badge_$pinId")
        pinBadge.assertIsDisplayed()
        pinBadge.assertWidthIsAtLeast(48.dp)
        pinBadge.assertHeightIsAtLeast(48.dp)
        pinBadge.assertContentDescriptionContains("Sunset Photo Spot", substring = true)
        pinBadge.performClick()
        assertEquals(pinId, selectedPinId)
    }

    @Test
    fun projectedWorldLabelOverlayEmitsNoPinTargetsWhenOnlyAvatarLabelsPresent() {
        val labels = listOf(
            ProjectedWorldLabel(
                localId = 1L,
                kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                text = "Bob Resident",
                screenX = 150f,
                screenY = 180f,
                distanceMeters = 5f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(412.dp, 844.dp)) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = MutableStateFlow(labels),
                        visible = true,
                        allowAvatarNames = true,
                        onSelectSpatialPin = {},
                    )
                }
            }
        }

        assertEquals(
            0,
            composeRule.onAllNodesWithTag("world_spatial_pin_badge_${UUID(0L, 0L)}").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun projectedWorldLabelOverlayDoesNotRecomposeAcross30PositionUpdatesWithZeroPins() {
        val metrics = ProjectedWorldLabelCompositionMetrics()
        val labelsFlow = MutableStateFlow(
            listOf(
                ProjectedWorldLabel(
                    localId = 1L,
                    kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                    text = "Bob Resident",
                    secondaryText = "5m",
                    screenX = 120f,
                    screenY = 180f,
                    distanceMeters = 5f,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalProjectedWorldLabelCompositionMetrics provides metrics) {
                    Box(Modifier.size(412.dp, 844.dp)) {
                        ProjectedWorldLabelOverlay(
                            labelsFlow = labelsFlow,
                            visible = true,
                            allowAvatarNames = true,
                            showSpatialPins = true,
                            onSelectSpatialPin = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val initialOverlayCompositions = metrics.overlayCompositions
        val initialHitTargetCompositions = metrics.hitTargetScopeCompositions

        repeat(30) { frame ->
            labelsFlow.value = listOf(
                ProjectedWorldLabel(
                    localId = 1L,
                    kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                    text = "Bob Resident",
                    secondaryText = "5m",
                    screenX = 120f + (frame + 1) * 4f,
                    screenY = 180f + (frame + 1) * 3f,
                    distanceMeters = 5f,
                ),
            )
            composeRule.waitForIdle()
        }

        val overlayRecompositions = metrics.overlayCompositions - initialOverlayCompositions
        val hitTargetRecompositions = metrics.hitTargetScopeCompositions - initialHitTargetCompositions
        assertEquals(
            "Zero-pin overlay should not recompose on 30 Hz camera movement",
            0,
            overlayRecompositions,
        )
        assertEquals(
            "Zero-pin overlay should stay on draw-only Canvas path without entering hit-target scope",
            0,
            metrics.hitTargetScopeCompositions,
        )
        assertEquals(0, hitTargetRecompositions)
    }

    @Test
    fun projectedWorldLabelOverlayMovesActiveSpatialPinInLayoutPhaseWithoutRecomposing() {
        val pinId = UUID.fromString("bbbbbbbb-1111-2222-3333-cccccccccccc")
        var selectedPinId: UUID? = null
        val metrics = ProjectedWorldLabelCompositionMetrics()
        val labelsFlow = MutableStateFlow(
            listOf(
                ProjectedWorldLabel(
                    localId = 0L,
                    kind = ProjectedWorldLabelKind.SPATIAL_PIN,
                    text = "Sunset Photo Spot",
                    secondaryText = "18m",
                    screenX = 100f,
                    screenY = 200f,
                    distanceMeters = 18f,
                    pinId = pinId,
                    pinCategory = SpatialPinCategory.PHOTO_SPOT,
                    pinColorArgb = SpatialPinColor.CYAN.argb,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalProjectedWorldLabelCompositionMetrics provides metrics) {
                    Box(Modifier.size(412.dp, 844.dp)) {
                        ProjectedWorldLabelOverlay(
                            labelsFlow = labelsFlow,
                            visible = true,
                            allowAvatarNames = true,
                            showSpatialPins = true,
                            onSelectSpatialPin = { selectedPinId = it },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val initialBounds = composeRule.onNodeWithTag("world_spatial_pin_badge_$pinId").getUnclippedBoundsInRoot()
        val initialOverlayCompositions = metrics.overlayCompositions
        val initialHitTargetCompositions = metrics.hitTargetScopeCompositions

        repeat(30) { frame ->
            labelsFlow.value = listOf(
                ProjectedWorldLabel(
                    localId = 0L,
                    kind = ProjectedWorldLabelKind.SPATIAL_PIN,
                    text = "Sunset Photo Spot",
                    secondaryText = "18m",
                    screenX = 100f + (frame + 1) * 5f,
                    screenY = 200f + (frame + 1) * 4f,
                    distanceMeters = 18f,
                    pinId = pinId,
                    pinCategory = SpatialPinCategory.PHOTO_SPOT,
                    pinColorArgb = SpatialPinColor.CYAN.argb,
                ),
            )
            composeRule.waitForIdle()
        }

        val overlayRecompositions = metrics.overlayCompositions - initialOverlayCompositions
        val hitTargetRecompositions = metrics.hitTargetScopeCompositions - initialHitTargetCompositions
        assertEquals(
            "Active spatial-pin overlay should not recompose when only screenX/screenY change",
            0,
            overlayRecompositions,
        )
        assertEquals(
            "Active spatial-pin hit-target scope should not recompose when only screenX/screenY change",
            0,
            hitTargetRecompositions,
        )

        val movedBadge = composeRule.onNodeWithTag("world_spatial_pin_badge_$pinId")
        val movedBounds = movedBadge.getUnclippedBoundsInRoot()
        assertTrue(
            "Spatial pin touch target should move right during layout phase (before=${initialBounds.left}, after=${movedBounds.left})",
            movedBounds.left > initialBounds.left,
        )
        assertTrue(
            "Spatial pin touch target should move down during layout phase (before=${initialBounds.top}, after=${movedBounds.top})",
            movedBounds.top > initialBounds.top,
        )
        movedBadge.performClick()
        assertEquals(pinId, selectedPinId)
    }

    @Test
    fun projectedWorldLabelOverlayMovesActiveXRayBadgeInLayoutPhaseWithoutRecomposing() {
        val avatarId = UUID.fromString("dddddddd-1111-2222-3333-eeeeeeeeeeee")
        var selectedAvatar: ProjectedWorldLabel? = null
        val metrics = ProjectedWorldLabelCompositionMetrics()
        val labelsFlow = MutableStateFlow(
            listOf(
                ProjectedWorldLabel(
                    localId = 42L,
                    kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                    text = "Heavy Guest",
                    secondaryText = "8.2m",
                    screenX = 110f,
                    screenY = 160f,
                    distanceMeters = 8.2f,
                    avatarFullId = avatarId,
                    arcScore = 142_000,
                    complexitySeverity = AvatarComplexitySeverity.OVER_LIMIT,
                    isJellyDoll = false,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalProjectedWorldLabelCompositionMetrics provides metrics) {
                    Box(Modifier.size(412.dp, 844.dp)) {
                        ProjectedWorldLabelOverlay(
                            labelsFlow = labelsFlow,
                            visible = true,
                            allowAvatarNames = true,
                            complexityXRayEnabled = true,
                            onSelectXRayAvatar = { selectedAvatar = it },
                            showSpatialPins = false,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val initialBounds = composeRule.onNodeWithTag("world_xray_arc_badge_$avatarId").getUnclippedBoundsInRoot()
        val initialOverlayCompositions = metrics.overlayCompositions
        val initialHitTargetCompositions = metrics.hitTargetScopeCompositions

        var latestLabel = labelsFlow.value.first()
        repeat(30) { frame ->
            latestLabel = latestLabel.copy(
                screenX = 110f + (frame + 1) * 5f,
                screenY = 160f + (frame + 1) * 4f,
            )
            labelsFlow.value = listOf(latestLabel)
            composeRule.waitForIdle()
        }

        val overlayRecompositions = metrics.overlayCompositions - initialOverlayCompositions
        val hitTargetRecompositions = metrics.hitTargetScopeCompositions - initialHitTargetCompositions
        assertEquals(
            "X-Ray overlay should not recompose when only screenX/screenY change",
            0,
            overlayRecompositions,
        )
        assertEquals(
            "X-Ray hit-target scope should not recompose when only screenX/screenY change",
            0,
            hitTargetRecompositions,
        )

        val movedBadge = composeRule.onNodeWithTag("world_xray_arc_badge_$avatarId")
        val movedBounds = movedBadge.getUnclippedBoundsInRoot()
        assertTrue(
            "X-Ray touch target should move right during layout phase (before=${initialBounds.left}, after=${movedBounds.left})",
            movedBounds.left > initialBounds.left,
        )
        assertTrue(
            "X-Ray touch target should move down during layout phase (before=${initialBounds.top}, after=${movedBounds.top})",
            movedBounds.top > initialBounds.top,
        )
        movedBadge.performClick()
        assertEquals(latestLabel, selectedAvatar)
    }

    @Test
    fun shouldShowProjectedSpatialPinsRequiresInactivePrivacyShieldAndNonEmptyRegionPins() {
        assertFalse(
            shouldShowProjectedSpatialPins(
                privacyShieldActive = false,
                hasActiveRegionSpatialPins = false,
            ),
        )
        assertFalse(
            shouldShowProjectedSpatialPins(
                privacyShieldActive = true,
                hasActiveRegionSpatialPins = true,
            ),
        )
        assertFalse(
            shouldShowProjectedSpatialPins(
                privacyShieldActive = true,
                hasActiveRegionSpatialPins = false,
            ),
        )
        assertTrue(
            shouldShowProjectedSpatialPins(
                privacyShieldActive = false,
                hasActiveRegionSpatialPins = true,
            ),
        )
    }

    @Test
    fun spatialPinDetailSheetInvokesWaypointShareEditExportAndConfirmedDelete() {
        val pin = SpatialPin(
            id = UUID.fromString("11111111-2222-3333-4444-555555555555"),
            gridScope = "agni",
            regionName = "Nautilus City",
            x = 142f,
            y = 112f,
            z = 26f,
            title = "Sunset Photo Spot",
            note = "Golden hour lens at 35mm",
            category = SpatialPinCategory.PHOTO_SPOT,
            color = SpatialPinColor.CYAN,
        )
        var waypointPin: SpatialPin? = null
        var sharedPin: SpatialPin? = null
        var editedPin: SpatialPin? = null
        var exportedPack = false
        var deletedPin: SpatialPin? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SpatialPinDetailSheet(
                    pin = pin,
                    regionPinCount = 3,
                    onSetWaypoint = { waypointPin = it },
                    onSharePin = { sharedPin = it },
                    onExportRegionPack = { exportedPack = true },
                    onEdit = { editedPin = it },
                    onDelete = { deletedPin = it },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("spatial_pin_detail_title").assertIsDisplayed()
        composeRule.onNodeWithText("Golden hour lens at 35mm").assertIsDisplayed()

        composeRule.onNodeWithTag("spatial_pin_set_waypoint_button").performClick()
        assertEquals(pin.id, waypointPin?.id)

        composeRule.onNodeWithTag("spatial_pin_share_button").performClick()
        assertEquals(pin.id, sharedPin?.id)

        composeRule.onNodeWithTag("spatial_pin_edit_button").performClick()
        assertEquals(pin.id, editedPin?.id)

        composeRule.onNodeWithTag("spatial_pin_export_pack_button").performClick()
        assertTrue(exportedPack)

        composeRule.onNodeWithTag("spatial_pin_delete_button").performClick()
        // Confirmation dialog should gate deletion until confirmed.
        assertEquals(null, deletedPin)
    }

    @Test
    fun spatialPinEditorSheetValidatesTitleAndSavesSelectedCategoryAndColor() {
        var savedPin: SpatialPin? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SpatialPinEditorSheet(
                    existingPin = null,
                    regionName = "Nautilus City",
                    x = 142f,
                    y = 112f,
                    z = 26f,
                    gridKey = "agni",
                    onSave = { savedPin = it },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("spatial_pin_editor_save").assertIsNotEnabled()
        composeRule.onNodeWithTag("spatial_pin_title_input").performTextInput("Pier Lantern")
        composeRule.onNodeWithTag("spatial_pin_note_input").performTextInput("Bring tripod")
        composeRule.onNodeWithTag("spatial_pin_category_${SpatialPinCategory.BUILD_NOTE.wireKey}").performClick()
        composeRule.onNodeWithTag("spatial_pin_color_${SpatialPinColor.AMBER.wireKey}").performClick()
        composeRule.onNodeWithTag("spatial_pin_editor_save").assertIsEnabled()
        composeRule.onNodeWithTag("spatial_pin_editor_save").performClick()

        val result = savedPin
        assertNotNull(result)
        assertEquals("Pier Lantern", result!!.title)
        assertEquals("Bring tripod", result.note)
        assertEquals(SpatialPinCategory.BUILD_NOTE, result.category)
        assertEquals(SpatialPinColor.AMBER, result.color)
        assertEquals("agni", result.gridScope)
        assertEquals("Nautilus City", result.regionName)
    }

    @Test
    fun uriSpatialPinImportSheetRequiresExplicitConfirmationBeforeImport() {
        var confirmed = false
        var dismissed = false
        val pending = PendingSpatialPinImport(
            pins = listOf(
                SharedSpatialPinEntry(
                    regionName = "Ahern",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    title = "Welcome Arch",
                    note = "Meet here",
                    category = SpatialPinCategory.LANDMARK,
                    color = SpatialPinColor.VIOLET,
                ),
            ),
            packTitle = "Ahern Tour",
            sourceLabel = "Nearby Chat",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriSpatialPinImportSheet(
                    pending = pending,
                    onConfirmImport = { confirmed = true },
                    onDismiss = { dismissed = true },
                )
            }
        }

        composeRule.onNodeWithText("Ahern Tour").assertIsDisplayed()
        composeRule.onNodeWithText("Welcome Arch").assertIsDisplayed()
        assertFalse(confirmed)

        composeRule.onNodeWithTag("uri_spatial_pin_import_cancel").performClick()
        assertTrue(dismissed)
        assertFalse(confirmed)

        composeRule.onNodeWithTag("uri_spatial_pin_import_confirm").performClick()
        assertTrue(confirmed)
    }

    @Test
    fun pinCountsAndUntitledImportPackUseQuantityResources() {
        RuntimeEnvironment.setQualifiers("+en")
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        assertEquals("1 pin", resources.getQuantityString(R.plurals.offline_hub_field_notes_pin_count_format, 1, 1))
        assertEquals("2 pins", resources.getQuantityString(R.plurals.offline_hub_field_notes_pin_count_format, 2, 2))
        assertEquals(
            "Import 21 Spatial Pins",
            resources.getQuantityString(R.plurals.spatial_pin_import_title_pack, 21, 21),
        )

        val firstPin = SharedSpatialPinEntry(
            regionName = "Ahern",
            x = 128f,
            y = 128f,
            z = 25f,
            title = "Welcome Arch",
            note = "Meet here",
            category = SpatialPinCategory.LANDMARK,
            color = SpatialPinColor.VIOLET,
        )
        val pending = PendingSpatialPinImport(
            pins = listOf(firstPin, firstPin.copy(title = "Pier")),
            packTitle = null,
            sourceLabel = "Nearby Chat",
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriSpatialPinImportSheet(pending = pending, onConfirmImport = {}, onDismiss = {})
            }
        }
        composeRule.onNodeWithText("Import 2 Spatial Pins").assertIsDisplayed()
    }

    @Test
    fun spatialPinDetailSheetExposesNonToggleableCategoryBadgeAndHeadingSemantics() {
        val pin = SpatialPin(
            id = UUID.fromString("22222222-3333-4444-5555-666666666666"),
            gridScope = "agni",
            regionName = "Nautilus City",
            x = 142f,
            y = 112f,
            z = 26f,
            title = "Sunset Photo Spot",
            note = "Golden hour lens at 35mm",
            category = SpatialPinCategory.PHOTO_SPOT,
            color = SpatialPinColor.CYAN,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SpatialPinDetailSheet(
                    pin = pin,
                    regionPinCount = 2,
                    onSetWaypoint = {},
                    onSharePin = {},
                    onEdit = {},
                    onDelete = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("spatial_pin_detail_title")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        val badgeNode = composeRule.onNodeWithTag("spatial_pin_detail_category")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertFalse(
            "Static category badge must not expose an interactive Role",
            SemanticsProperties.Role in badgeNode.config,
        )
        assertFalse(
            "Static category badge must not expose Selected semantics",
            SemanticsProperties.Selected in badgeNode.config,
        )
        assertFalse(
            "Static category badge must not expose ToggleableState semantics",
            SemanticsProperties.ToggleableState in badgeNode.config,
        )
        assertFalse(
            "Static category badge must not expose Disabled semantics",
            SemanticsProperties.Disabled in badgeNode.config,
        )
        assertFalse(
            "Static category badge must not expose OnClick semantics",
            SemanticsActions.OnClick in badgeNode.config,
        )

        val contentDescriptions = badgeNode.config[SemanticsProperties.ContentDescription]
        assertTrue(
            "Expected badge contentDescription to contain Photo, got $contentDescriptions",
            contentDescriptions.any { it.contains("Photo") },
        )
        val stateDescription = badgeNode.config[SemanticsProperties.StateDescription]
        assertEquals("Category", stateDescription)
        assertNotEquals(
            "Badge stateDescription must not duplicate the category label",
            contentDescriptions.firstOrNull(),
            stateDescription,
        )
    }

    @Test
    fun spatialPinEditorAndImportSheetsExposeHeadingsAndSelectableGroups() {
        var showImportSheet by mutableStateOf(false)
        val pending = PendingSpatialPinImport(
            pins = listOf(
                SharedSpatialPinEntry(
                    regionName = "Ahern",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    title = "Welcome Arch",
                    note = "Meet here",
                    category = SpatialPinCategory.LANDMARK,
                    color = SpatialPinColor.VIOLET,
                ),
            ),
            packTitle = "Ahern Tour",
            sourceLabel = "Nearby Chat",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (!showImportSheet) {
                    SpatialPinEditorSheet(
                        existingPin = null,
                        regionName = "Nautilus City",
                        x = 142f,
                        y = 112f,
                        z = 26f,
                        gridKey = "agni",
                        onSave = {},
                        onDismiss = {},
                    )
                } else {
                    UriSpatialPinImportSheet(
                        pending = pending,
                        onConfirmImport = {},
                        onDismiss = {},
                    )
                }
            }
        }

        val headingMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        composeRule.onNodeWithText("Drop 3D Spatial Pin").assert(headingMatcher)
        composeRule.onNodeWithText("Category").assert(headingMatcher)
        composeRule.onNodeWithText("Pin color").assert(headingMatcher)

        val categoryChipNode = composeRule
            .onNodeWithTag("spatial_pin_category_${SpatialPinCategory.PHOTO_SPOT.wireKey}")
            .fetchSemanticsNode()
        assertTrue(
            "Category picker container must expose SelectableGroup semantics",
            hasAncestorWithSelectableGroup(categoryChipNode),
        )

        val colorSwatchNode = composeRule
            .onNodeWithTag("spatial_pin_color_${SpatialPinColor.CYAN.wireKey}")
            .fetchSemanticsNode()
        assertTrue(
            "Color swatch container must expose SelectableGroup semantics",
            hasAncestorWithSelectableGroup(colorSwatchNode),
        )

        composeRule.runOnIdle { showImportSheet = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("uri_spatial_pin_import_title")
            .assertIsDisplayed()
            .assert(headingMatcher)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun spatialPinEditorSheetWrapsColorSwatchesInside320dpOnStandardAndComfortableDensities() {
        val standardPack = LayoutPacks.ALL.first { it.densityProfile == DensityProfile.STANDARD }
        val comfortablePack = LayoutPacks.ALL.first { it.densityProfile == DensityProfile.COMFORTABLE }
        var activePack by mutableStateOf(standardPack)
        var viewportWidthPx = 0f

        composeRule.setContent {
            val density = LocalDensity.current
            viewportWidthPx = with(density) { 320.dp.toPx() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                SpatialPinEditorSheet(
                    existingPin = null,
                    regionName = "Nautilus City",
                    x = 142f,
                    y = 112f,
                    z = 26f,
                    gridKey = "agni",
                    onSave = {},
                    onDismiss = {},
                )
            }
        }

        for (pack in listOf(standardPack, comfortablePack)) {
            composeRule.runOnIdle { activePack = pack }
            composeRule.waitForIdle()

            composeRule
                .onNodeWithTag("spatial_pin_color_${SpatialPinColor.entries.last().wireKey}")
                .performScrollTo()

            val swatchBounds = SpatialPinColor.entries.map { swatch ->
                val node = composeRule.onNodeWithTag("spatial_pin_color_${swatch.wireKey}")
                node.assertWidthIsAtLeast(48.dp)
                node.assertHeightIsAtLeast(48.dp)
                node.fetchSemanticsNode().boundsInRoot
            }

            for ((index, bounds) in swatchBounds.withIndex()) {
                assertTrue(
                    "Swatch $index left (${bounds.left}) should stay >= 0 on ${pack.densityProfile}",
                    bounds.left >= -1f,
                )
                assertTrue(
                    "Swatch $index right (${bounds.right}) should stay within 320dp ($viewportWidthPx px) on ${pack.densityProfile}",
                    bounds.right <= viewportWidthPx + 1f,
                )
            }

            val distinctRows = swatchBounds.map { it.top.roundToInt() }.distinct()
            assertTrue(
                "Expected 5 swatches to wrap onto >= 2 rows at 320dp on ${pack.densityProfile}, tops=$distinctRows",
                distinctRows.size >= 2,
            )
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun spatialPinSheetsStackButtonsAndAdaptHeaderAt320dpAnd2xFontScale() {
        var activeSheet by mutableIntStateOf(0)
        val pin = SpatialPin(
            id = UUID.fromString("33333333-4444-5555-6666-777777777777"),
            gridScope = "agni",
            regionName = "Nautilus City",
            x = 142f,
            y = 112f,
            z = 26f,
            title = "Sunset Photo Spot Overlooking the Harbor",
            note = "Golden hour lens at 35mm",
            category = SpatialPinCategory.PHOTO_SPOT,
            color = SpatialPinColor.CYAN,
        )
        val pending = PendingSpatialPinImport(
            pins = listOf(
                SharedSpatialPinEntry(
                    regionName = "Ahern",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    title = "Welcome Arch",
                    note = "Meet here",
                    category = SpatialPinCategory.LANDMARK,
                    color = SpatialPinColor.VIOLET,
                ),
            ),
            packTitle = "Ahern Tour",
            sourceLabel = "Nearby Chat",
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    when (activeSheet) {
                        0 -> SpatialPinEditorSheet(
                            existingPin = null,
                            regionName = "Nautilus City",
                            x = 142f,
                            y = 112f,
                            z = 26f,
                            gridKey = "agni",
                            onSave = {},
                            onDismiss = {},
                        )

                        1 -> UriSpatialPinImportSheet(
                            pending = pending,
                            onConfirmImport = {},
                            onDismiss = {},
                        )

                        else -> SpatialPinDetailSheet(
                            pin = pin,
                            regionPinCount = 3,
                            onSetWaypoint = {},
                            onSharePin = {},
                            onExportRegionPack = {},
                            onEdit = {},
                            onDelete = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        // 1. SpatialPinEditorSheet: Cancel stacked above Save with >= 48dp targets
        val editorCancel = composeRule.onNodeWithTag("spatial_pin_editor_cancel")
        val editorSave = composeRule.onNodeWithTag("spatial_pin_editor_save")
        editorCancel.performScrollTo().assertHeightIsAtLeast(48.dp)
        editorSave.performScrollTo().assertHeightIsAtLeast(48.dp)
        val editorCancelBounds = editorCancel.fetchSemanticsNode().boundsInRoot
        val editorSaveBounds = editorSave.fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Editor Save button (${editorSaveBounds.top}) must stack below Cancel (${editorCancelBounds.bottom}) at 320dp / 2.0f",
            editorSaveBounds.top >= editorCancelBounds.bottom - 1f,
        )

        // 2. UriSpatialPinImportSheet: Cancel stacked above Import with >= 48dp targets
        composeRule.runOnIdle { activeSheet = 1 }
        composeRule.waitForIdle()
        val importCancel = composeRule.onNodeWithTag("uri_spatial_pin_import_cancel")
        val importConfirm = composeRule.onNodeWithTag("uri_spatial_pin_import_confirm")
        importCancel.performScrollTo().assertHeightIsAtLeast(48.dp)
        importConfirm.performScrollTo().assertHeightIsAtLeast(48.dp)
        val importCancelBounds = importCancel.fetchSemanticsNode().boundsInRoot
        val importConfirmBounds = importConfirm.fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Import Confirm button (${importConfirmBounds.top}) must stack below Cancel (${importCancelBounds.bottom}) at 320dp / 2.0f",
            importConfirmBounds.top >= importCancelBounds.bottom - 1f,
        )

        // 3. SpatialPinDetailSheet: Category badge drops below header title and actions remain reachable
        composeRule.runOnIdle { activeSheet = 2 }
        composeRule.waitForIdle()
        val detailTitleBounds = composeRule.onNodeWithTag("spatial_pin_detail_title")
            .fetchSemanticsNode().boundsInRoot
        val detailBadgeBounds = composeRule.onNodeWithTag("spatial_pin_detail_category")
            .fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Detail category badge (${detailBadgeBounds.top}) must stack below title (${detailTitleBounds.bottom}) at 320dp / 2.0f",
            detailBadgeBounds.top >= detailTitleBounds.bottom - 1f,
        )
        composeRule.onNodeWithTag("spatial_pin_set_waypoint_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("spatial_pin_share_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun shareSpatialPinSlurlFallsBackToClipboardAndSurfacesLocalizedUnavailableNotice() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val failingContext = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent?): Unit = throw ActivityNotFoundException("No share app")

            override fun startActivity(intent: Intent?, options: Bundle?): Unit = throw ActivityNotFoundException("No share app")
        }
        val slurl = "secondlife://Ahern/128/128/25"

        val result = shareSpatialPinSlurl(
            context = failingContext,
            slurl = slurl,
            chooserTitle = "Share Pin",
        )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is ActivityNotFoundException)
        val cm = app.getSystemService(ClipboardManager::class.java)
        assertEquals(slurl, cm?.primaryClip?.getItemAt(0)?.text?.toString())

        val account = OfflineHubAccountOption(
            gridKey = "secondlife",
            gridLabel = "Second Life",
            residentName = "Alice Resident",
            canonicalScope = "secondlife|alice resident",
            legacyAccountKey = "secondlife|alice resident",
        )
        val pin = SpatialPin(
            id = UUID.fromString("11111111-2222-3333-4444-555555555555"),
            regionName = "Ahern",
            x = 128f,
            y = 128f,
            z = 25f,
            title = "Photo Overlook",
            note = "Golden hour spot",
            category = SpatialPinCategory.PHOTO_SPOT,
            color = SpatialPinColor.CYAN,
            gridScope = "secondlife",
        )
        val _ = app.host.spatialPinStore.upsertPin(account.canonicalScope, pin)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineTravelJournalTab(
                        host = app.host,
                        account = account,
                        onConnectAndTeleport = {},
                        launchShareIntent = { throw ActivityNotFoundException("No share handler") },
                        initialSection = OfflineTravelJournalSection.FIELD_NOTES,
                    )
                }
            }

            val shareButtonTag = "offline_hub_field_note_share_${pin.id}"
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithTag(shareButtonTag).fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag(shareButtonTag).assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            val _ = composeRule
                .onNodeWithText(app.getString(FeatureWorldToolsR.string.spatial_pin_share_unavailable))
                .assertIsDisplayed()
        } finally {
            val _ = app.host.spatialPinStore.deletePin(account.canonicalScope, pin.id)
        }
    }

    private fun hasAncestorWithSelectableGroup(node: SemanticsNode): Boolean {
        var current = node.parent
        while (current != null) {
            if (SemanticsProperties.SelectableGroup in current.config) {
                return true
            }
            current = current.parent
        }
        return false
    }
}
