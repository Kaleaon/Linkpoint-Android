package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ProjectedSpatialPinsTest {
    private val forwardCameraPose = CameraPose(
        eye = Vec3(0f, 0f, 0f),
        center = Vec3(0f, 10f, 0f),
        up = Vec3(0f, 0f, 1f),
    )

    @Test
    fun projectLabelsEmitsSpatialPinsWithinRangeAndRespectsCap() {
        val scene = SceneStore()
        val pins = (1..20).map { idx ->
            SpatialPin(
                id = UUID(0L, idx.toLong()),
                gridScope = "agni",
                regionName = "Ahern",
                x = 0f,
                y = idx * 4f,
                z = 0f,
                title = "Pin $idx",
                category = SpatialPinCategory.PHOTO_SPOT,
                color = SpatialPinColor.CYAN,
            )
        } + SpatialPin(
            id = UUID(0L, 999L),
            gridScope = "agni",
            regionName = "Ahern",
            x = 0f,
            y = 150f, // beyond 96m default pin range
            z = 0f,
            title = "Too Far",
        )

        val projected = WorldLabelProjector.projectLabels(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = forwardCameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 500f,
            selfLocalId = null,
            width = 1080,
            height = 1920,
            showHoverText = false,
            showAvatarNameplates = false,
            allowAvatarNames = false,
            spatialPins = pins,
            showSpatialPins = true,
            maxSpatialPins = 12,
        )

        assertEquals(12, projected.size)
        assertTrue(projected.all { it.kind == ProjectedWorldLabelKind.SPATIAL_PIN })
        assertTrue(projected.none { it.text == "Too Far" })
        // Nearest pin should be projected first
        assertEquals("Pin 1", projected.first().text)
        assertEquals(SpatialPinCategory.PHOTO_SPOT, projected.first().pinCategory)
        assertEquals(SpatialPinColor.CYAN.argb, projected.first().pinColorArgb)
        assertEquals(UUID(0L, 1L), projected.first().pinId)
    }

    @Test
    fun labelsChangedDetectsPinMetadataEdits() {
        val id = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val a = ProjectedWorldLabel(
            localId = 0L,
            kind = ProjectedWorldLabelKind.SPATIAL_PIN,
            text = "Pier",
            secondaryText = "12m",
            screenX = 100f,
            screenY = 200f,
            distanceMeters = 12f,
            pinId = id,
            pinCategory = SpatialPinCategory.PHOTO_SPOT,
            pinColorArgb = SpatialPinColor.CYAN.argb,
        )
        val same = a.copy()
        val recolored = a.copy(pinColorArgb = SpatialPinColor.AMBER.argb)
        val recategorized = a.copy(pinCategory = SpatialPinCategory.BUILD_NOTE)

        assertFalse(WorldLabelProjector.labelsChanged(listOf(a), listOf(same)))
        assertTrue(WorldLabelProjector.labelsChanged(listOf(a), listOf(recolored)))
        assertTrue(WorldLabelProjector.labelsChanged(listOf(a), listOf(recategorized)))
    }

    @Test
    fun coordinatorClearsSpatialPinLabelsImmediatelyWhenToggledOff() {
        val scene = SceneStore()
        val coordinator = SharedProjectedWorldLabelCoordinator()
        val pin = SpatialPin(
            id = UUID.fromString("11111111-2222-3333-4444-555555555555"),
            gridScope = "agni",
            regionName = "Ahern",
            x = 0f,
            y = 10f,
            z = 0f,
            title = "Anchor",
        )
        coordinator.showAvatarNameplateLabels = false
        coordinator.showHoverTextLabels = false
        coordinator.spatialPins = listOf(pin)
        coordinator.showSpatialPinLabels = true

        coordinator.update(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = forwardCameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 500f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 1_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )
        assertEquals(1, coordinator.projectedWorldLabels.value.size)

        coordinator.showSpatialPinLabels = false
        assertTrue(coordinator.projectedWorldLabels.value.isEmpty())
    }
}
