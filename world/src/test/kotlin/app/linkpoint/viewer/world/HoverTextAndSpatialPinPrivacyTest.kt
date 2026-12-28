package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.SharedHudPassCoordinator
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class HoverTextAndSpatialPinPrivacyTest {

    @Test
    fun projectedLabelCoordinatorGatesWorldAndHudHoverTextIndependently() {
        val store = SceneStore()
        val selfAv = SimObject(
            localId = 1L,
            fullId = UUID(1L, 1L),
            pcode = PCode.AVATAR,
            position = Vec3(0f, 0f, 2f),
        )
        store.putForTest(selfAv)
        store.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID(1L, 101L),
                pcode = PCode.PRIM,
                position = Vec3(8f, 0f, 2f),
                scale = Vec3(0.5f, 0.5f, 0.5f),
                text = "World Sign",
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )
        val hudLabel = ProjectedWorldLabel(
            localId = 500L,
            kind = ProjectedWorldLabelKind.HOVER_TEXT,
            text = "HUD Status",
            screenX = 400f,
            screenY = 300f,
            distanceMeters = 0f,
            isHud = true,
        )

        val coordinator = SharedProjectedWorldLabelCoordinator()
        val pose = CameraPose(eye = Vec3(0f, 0f, 2f), center = Vec3(10f, 0f, 2f), up = Vec3(0f, 0f, 1f))
        var now = 1_000_000_000L

        fun tick() {
            now += WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS
            coordinator.update(
                scene = store,
                selfAvatarId = selfAv.fullId,
                knownNameProvider = { null },
                pose = pose,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 128f,
                selfLocalId = selfAv.localId,
                viewportWidth = 1000,
                viewportHeight = 800,
                nowNanos = now,
                destroyed = false,
                cubemapPoseOverride = null,
                stereoPreviewEnabled = false,
                lastStereoEyes = null,
                hudHoverLabelsProvider = { listOf(hudLabel) },
                hideSelfAttachments = true,
            )
        }

        // Both enabled -> both world and HUD hovertext present.
        tick()
        assertEquals(setOf(101L, 500L), coordinator.projectedWorldLabels.value.map { it.localId }.toSet())

        // Disabling world hovertext hides world label immediately while keeping HUD label.
        coordinator.showWorldHoverTextLabels = false
        assertEquals(listOf(500L), coordinator.projectedWorldLabels.value.map { it.localId })
        tick()
        assertEquals(listOf(500L), coordinator.projectedWorldLabels.value.map { it.localId })

        // Re-enabling world and disabling HUD hides HUD label immediately while keeping world label.
        coordinator.showWorldHoverTextLabels = true
        tick()
        assertEquals(setOf(101L, 500L), coordinator.projectedWorldLabels.value.map { it.localId }.toSet())

        coordinator.showHudHoverTextLabels = false
        assertEquals(listOf(101L), coordinator.projectedWorldLabels.value.map { it.localId })
        tick()
        assertEquals(listOf(101L), coordinator.projectedWorldLabels.value.map { it.localId })

        // Combined toggle still disables both.
        coordinator.showHoverTextLabels = false
        assertTrue(coordinator.projectedWorldLabels.value.isEmpty())
    }

    @Test
    fun sharedHudPassCoordinatorGatesProjectedHoverLabelsAndMarksIsHud() {
        val store = SceneStore()
        val selfAv = SimObject(
            localId = 1L,
            fullId = UUID(2L, 1L),
            pcode = PCode.AVATAR,
            position = Vec3(0f, 0f, 2f),
        )
        val hudRootId = 700L
        store.putForTest(selfAv)
        store.putForTest(
            SimObject(
                localId = hudRootId,
                fullId = UUID(2L, hudRootId),
                parentId = selfAv.localId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.05f, 0.3f, 0.15f),
                text = "HUD Gauge: 95%",
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )

        var allowHudHoverText = true
        val hudCoordinator = SharedHudPassCoordinator(
            scene = store,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 1f },
            geometrySignature = { 0 },
            canShowHudHoverTextProvider = { allowHudHoverText },
        )

        val visible = hudCoordinator.projectedHoverLabels(
            visibleIds = listOf(hudRootId),
            transformFor = { HudLayoutTransform() },
            viewWidth = 1000,
            viewHeight = 800,
        )
        assertEquals(1, visible.size)
        assertTrue(visible[0].isHud)
        assertEquals("HUD Gauge: 95%", visible[0].text)

        allowHudHoverText = false
        val suppressed = hudCoordinator.projectedHoverLabels(
            visibleIds = listOf(hudRootId),
            transformFor = { HudLayoutTransform() },
            viewWidth = 1000,
            viewHeight = 800,
        )
        assertTrue(suppressed.isEmpty())
    }
}
