package app.linkpoint.viewer.world

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.model.OverheadChatUtterance
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.ui.HOVER_TEXT_COLOR_CACHE_MAX_ENTRIES
import app.linkpoint.viewer.ui.HOVER_TEXT_PILL_ALPHA
import app.linkpoint.viewer.ui.HoverTextColorCache
import app.linkpoint.viewer.ui.PROJECTED_LABEL_TEXT_CACHE_SIZE
import app.linkpoint.viewer.ui.resolveHoverTextColor
import app.linkpoint.viewer.world.shared.AvatarNameplateRenderConfig
import app.linkpoint.viewer.world.shared.ProjectedVoiceCaptionInput
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.SharedHudPassCoordinator
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.UUID

class ProjectedWorldLabelsTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSources(
        *(
            if (moduleDir == "world" && packageName == "app.linkpoint.viewer.world.gles") {
                arrayOf("world" to "app.linkpoint.viewer.world.gles", "world" to "app.linkpoint.viewer.world")
            } else {
                arrayOf(moduleDir to packageName)
            }
            ),
    )

    @Test
    fun `projectWorldPoint projects center, right, up, and rejects behind camera`() {
        val pose = CameraPose(
            eye = Vec3(0f, 0f, 2f),
            center = Vec3(10f, 0f, 2f),
            up = Vec3(0f, 0f, 1f),
        )

        val center = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(10f, 0f, 2f),
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1000,
            height = 2000,
        )
        assertNotNull(center)
        assertEquals(500f, center!!.x, 0.5f)
        assertEquals(1000f, center.y, 0.5f)

        val rightAndUp = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(10f, -2f, 4f),
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1000,
            height = 2000,
        )
        assertNotNull(rightAndUp)
        assertTrue("Point to the right should have x > center", rightAndUp!!.x > 500f)
        assertTrue("Point above eye should have y < center", rightAndUp.y < 1000f)

        val behind = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(-5f, 0f, 2f),
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1000,
            height = 2000,
        )
        assertNull(behind)
    }

    @Test
    fun `projectLabels filters blank, zero-alpha, water markers, HUD attachments, local avatar, and blacklisted items`() {
        val store = SceneStore()
        val selfId = UUID(1L, 1L)
        val friendId = UUID(1L, 2L)
        val blockedAvId = UUID(1L, 3L)
        val vendorId = UUID(2L, 10L)
        val blockedObjId = UUID(2L, 11L)

        // Local avatar (must be excluded)
        store.putForTest(
            SimObject(
                localId = 1L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(8f, 0f, 2f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )
        // Nearby friend avatar (must be included with resolved name & distance)
        store.putForTest(
            SimObject(
                localId = 2L,
                fullId = friendId,
                pcode = PCode.AVATAR,
                position = Vec3(10f, 0f, 2f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )
        // Derendered avatar (must be excluded)
        store.putForTest(
            SimObject(
                localId = 3L,
                fullId = blockedAvId,
                pcode = PCode.AVATAR,
                position = Vec3(11f, 0f, 2f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )
        // Visible multi-line colored vendor hover text
        val goldArgb = 0xFFFFC640.toInt()
        store.putForTest(
            SimObject(
                localId = 10L,
                fullId = vendorId,
                pcode = PCode.PRIM,
                position = Vec3(12f, -1f, 2f),
                scale = Vec3(1f, 1f, 1f),
                text = "Cyber Jacket · L\$250\nTap to buy",
                textColor = goldArgb,
            ),
        )
        // Zero-alpha hover text (must be excluded)
        store.putForTest(
            SimObject(
                localId = 11L,
                fullId = UUID(2L, 12L),
                pcode = PCode.PRIM,
                position = Vec3(12f, 1f, 2f),
                text = "Zero alpha",
                textColor = 0x00FFFFFF,
            ),
        )
        // Water-prim U+2800 marker (must be excluded)
        store.putForTest(
            SimObject(
                localId = 12L,
                fullId = UUID(2L, 13L),
                pcode = PCode.PRIM,
                position = Vec3(13f, 0f, 2f),
                text = WaterPrim.MARKER.toString(),
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )
        // Blank hover text (must be excluded)
        store.putForTest(
            SimObject(
                localId = 13L,
                fullId = UUID(2L, 14L),
                pcode = PCode.PRIM,
                position = Vec3(13f, 1f, 2f),
                text = "   ",
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )
        // Worn body attachment with hover text (must be projected via owner avatar bone transform)
        store.putForTest(
            SimObject(
                localId = 14L,
                fullId = UUID(2L, 15L),
                parentId = 2L,
                attachmentPoint = 2,
                pcode = PCode.PRIM,
                position = Vec3(0f, 0f, 0.2f),
                text = "Worn title",
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )
        // Worn HUD attachment with hover text (must be excluded from world projection; handled by HUD pass)
        store.putForTest(
            SimObject(
                localId = 16L,
                fullId = UUID(2L, 17L),
                parentId = 1L,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                text = "HUD status",
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )
        // Derendered object with hover text (must be excluded)
        store.putForTest(
            SimObject(
                localId = 15L,
                fullId = blockedObjId,
                pcode = PCode.PRIM,
                position = Vec3(14f, 0f, 2f),
                text = "Blacklisted vendor",
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )

        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val names = mapOf(friendId to "Aria Vance", selfId to "Local Resident")

        val labels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            width = 1080,
            height = 2400,
            showHoverText = true,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            derenderedIds = setOf(blockedAvId, blockedObjId),
        )

        assertEquals(3, labels.size)
        val byId = labels.associateBy { it.localId }
        val nameplate = byId.getValue(2L)
        assertEquals(ProjectedWorldLabelKind.AVATAR_NAMEPLATE, nameplate.kind)
        assertEquals("Aria Vance", nameplate.text)
        assertEquals(WorldLabelProjector.formatDistanceMeters(10f), nameplate.secondaryText)

        val wornTitle = byId.getValue(14L)
        assertEquals(ProjectedWorldLabelKind.HOVER_TEXT, wornTitle.kind)
        assertEquals("Worn title", wornTitle.text)

        val hover = byId.getValue(10L)
        assertEquals(ProjectedWorldLabelKind.HOVER_TEXT, hover.kind)
        assertEquals("Cyber Jacket · L\$250\nTap to buy", hover.text)
        assertEquals(goldArgb, hover.textColorArgb)
        assertFalse("HUD attachment must be excluded from world label projection", byId.containsKey(16L))

        // When RLVa disables names (allowAvatarNames = false), avatar nameplates disappear immediately while hover text remains.
        val rlvaRestricted = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            width = 1080,
            height = 2400,
            showHoverText = true,
            showAvatarNameplates = true,
            allowAvatarNames = false,
            derenderedIds = setOf(blockedAvId, blockedObjId),
        )
        assertEquals(listOf(14L, 10L), rlvaRestricted.map { it.localId })
    }

    @Test
    fun `projectLabels enforces 40m distance cutoff and 32 closest label cap`() {
        val store = SceneStore()
        for (i in 1..45) {
            store.putForTest(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID(9L, i.toLong()),
                    pcode = PCode.PRIM,
                    position = Vec3(3f + i * 0.6f, 0f, 2f),
                    text = "Vendor #$i",
                    textColor = SimObject.DEFAULT_TEXT_COLOR,
                ),
            )
        }
        // Beyond 40m cutoff
        store.putForTest(
            SimObject(
                localId = 999L,
                fullId = UUID(9L, 999L),
                pcode = PCode.PRIM,
                position = Vec3(45f, 0f, 2f),
                text = "Too Far",
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )

        val pose = CameraPose(eye = Vec3(0f, 0f, 2f), center = Vec3(10f, 0f, 2f), up = Vec3(0f, 0f, 1f))
        val labels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1080,
            height = 2400,
            showHoverText = true,
            showAvatarNameplates = true,
            allowAvatarNames = true,
        )

        assertEquals(WorldLabelProjector.MAX_VISIBLE_LABELS, labels.size)
        assertEquals(1L, labels.first().localId)
        assertEquals(32L, labels.last().localId)
        assertFalse(labels.any { it.localId == 999L })
    }

    @Test
    fun `labelsChanged suppresses sub-pixel jitter and detects text or color updates`() {
        val base = listOf(
            ProjectedWorldLabel(
                localId = 10L,
                kind = ProjectedWorldLabelKind.HOVER_TEXT,
                text = "Tip Jar",
                textColorArgb = 0xFF2FD9F4.toInt(),
                screenX = 500f,
                screenY = 800f,
                distanceMeters = 5f,
            ),
        )
        val jitter = listOf(base[0].copy(screenX = 500.2f, screenY = 799.8f))
        assertFalse(WorldLabelProjector.labelsChanged(base, jitter))

        val moved = listOf(base[0].copy(screenX = 502.0f))
        assertTrue(WorldLabelProjector.labelsChanged(base, moved))

        val recolored = listOf(base[0].copy(textColorArgb = 0xFFFFC640.toInt()))
        assertTrue(WorldLabelProjector.labelsChanged(base, recolored))
    }

    @Test
    fun `dual-backend parity, overlay layering, RLVa enforcement, and QuickPrefs toggles are wired`() {
        val engine = loadPackage("world", "app.linkpoint.viewer.world")
        val filament = loadPackage("world", "app.linkpoint.viewer.world")
        val gles = loadPackage("world", "app.linkpoint.viewer.world.gles")
        val coordinator = loadPackage("world", "app.linkpoint.viewer.world.shared")
        val screen = loadPackage("app", "app.linkpoint.viewer.ui") +
            "\n" + loadPackage("app", "app.linkpoint.viewer.ui") +
            "\n" + loadPackage("app", "app.linkpoint.viewer.ui") +
            "\n" + loadPackage("app", "app.linkpoint.viewer.ui")
        val quickPrefs = loadPackage("app", "app.linkpoint.viewer.ui")
        val prefs = loadPackage("viewer-data", "app.linkpoint.viewer.data")
        val host = loadPackage("viewer-host", "app.linkpoint.viewer")

        assertTrue(engine.contains("val projectedWorldLabels: StateFlow<List<ProjectedWorldLabel>>"))
        assertTrue(filament.contains("SharedProjectedWorldLabelCoordinator"))
        assertTrue(gles.contains("SharedProjectedWorldLabelCoordinator"))
        assertTrue(coordinator.contains("WorldLabelProjector.projectLabels("))

        // Overlay must be layered above WorldSurfaceView and beneath RLVa vision-sphere and WorldCenterReticle.
        val surfaceIdx = screen.indexOf("world_surface_view")
        val overlayIdx = screen.indexOf("ProjectedWorldLabelOverlay(")
        val rlvaSphereIdx = screen.indexOf("rlva_vision_sphere_overlay")
        val reticleIdx = screen.indexOf("WorldCenterReticle(")
        assertTrue("ProjectedWorldLabelOverlay must follow WorldSurfaceView", surfaceIdx in 0 until overlayIdx)
        assertTrue("ProjectedWorldLabelOverlay must precede RLVa vision sphere", overlayIdx < rlvaSphereIdx)
        assertTrue("ProjectedWorldLabelOverlay must precede WorldCenterReticle", overlayIdx < reticleIdx)
        assertTrue("WorldScreen must gate avatar names with RLVa canShowNames()", screen.contains("host.session.rlva.canShowNames()"))
        assertTrue("WorldScreen must hide overlay in Zen Mode and 360 capture", screen.contains("!zenMode && !capturing360"))

        // Quick-Prefs persisted toggles using ThemedSwitchRow and string resources.
        assertTrue(prefs.contains("var showHoverText: Boolean"))
        assertTrue(prefs.contains("var showAvatarNameplates: Boolean"))
        assertTrue(host.contains("fun setShowHoverText("))
        assertTrue(host.contains("fun setShowAvatarNameplates("))
        assertTrue(quickPrefs.contains("R.string.world_quick_prefs_hover_text"))
        assertTrue(quickPrefs.contains("R.string.world_quick_prefs_avatar_nameplates"))
        assertTrue(quickPrefs.contains("quick_prefs_hover_text"))
        assertTrue(quickPrefs.contains("quick_prefs_avatar_nameplates"))
    }

    @Test
    fun `coordinator throttles updates within MIN_UPDATE_INTERVAL_NANOS and projects after interval`() {
        val store = SceneStore()
        store.putForTest(
            SimObject(
                localId = 10L,
                fullId = UUID(3L, 10L),
                pcode = PCode.PRIM,
                position = Vec3(10f, 0f, 2f),
                text = "First Sign",
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )
        val pose = CameraPose(eye = Vec3(0f, 0f, 2f), center = Vec3(10f, 0f, 2f), up = Vec3(0f, 0f, 1f))
        val coordinator = SharedProjectedWorldLabelCoordinator()
        val t0 = 1_000_000_000L

        coordinator.update(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = t0,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )
        assertEquals(listOf("First Sign"), coordinator.projectedWorldLabels.value.map { it.text })

        // Add a second object and update within the throttle window: must be skipped.
        store.putForTest(
            SimObject(
                localId = 11L,
                fullId = UUID(3L, 11L),
                pcode = PCode.PRIM,
                position = Vec3(12f, 0f, 2f),
                text = "Second Sign",
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )
        coordinator.update(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = t0 + WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS - 1L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )
        assertEquals(listOf("First Sign"), coordinator.projectedWorldLabels.value.map { it.text })

        // Once the throttle interval elapses, the new label is projected.
        coordinator.update(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = t0 + WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )
        assertEquals(listOf("First Sign", "Second Sign"), coordinator.projectedWorldLabels.value.map { it.text })
    }

    @Test
    fun `coordinator prunes disabled label kinds immediately and resets throttle on flag toggle`() {
        val store = SceneStore()
        val friendId = UUID(4L, 2L)
        store.putForTest(
            SimObject(
                localId = 2L,
                fullId = friendId,
                pcode = PCode.AVATAR,
                position = Vec3(10f, 0f, 2f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )
        store.putForTest(
            SimObject(
                localId = 10L,
                fullId = UUID(4L, 10L),
                pcode = PCode.PRIM,
                position = Vec3(12f, 0f, 2f),
                text = "Shop Info",
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )
        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val names = mapOf(friendId to "Nova Lin")
        val coordinator = SharedProjectedWorldLabelCoordinator()
        val t0 = 2_000_000_000L

        fun runUpdate(nowNanos: Long) {
            coordinator.update(
                scene = store,
                selfAvatarId = null,
                knownNameProvider = names::get,
                pose = pose,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 128f,
                selfLocalId = null,
                viewportWidth = 1080,
                viewportHeight = 2400,
                nowNanos = nowNanos,
                destroyed = false,
                cubemapPoseOverride = null,
                stereoPreviewEnabled = false,
                lastStereoEyes = null,
            )
        }

        runUpdate(t0)
        assertEquals(
            listOf(ProjectedWorldLabelKind.AVATAR_NAMEPLATE, ProjectedWorldLabelKind.HOVER_TEXT),
            coordinator.projectedWorldLabels.value.map { it.kind },
        )

        // Disabling hover text prunes HOVER_TEXT immediately without waiting for the next frame.
        coordinator.showHoverTextLabels = false
        assertEquals(
            listOf(ProjectedWorldLabelKind.AVATAR_NAMEPLATE),
            coordinator.projectedWorldLabels.value.map { it.kind },
        )

        // Re-enabling resets the throttle timer so the very next update projects immediately.
        coordinator.showHoverTextLabels = true
        runUpdate(t0 + 1_000_000L)
        assertEquals(
            listOf(ProjectedWorldLabelKind.AVATAR_NAMEPLATE, ProjectedWorldLabelKind.HOVER_TEXT),
            coordinator.projectedWorldLabels.value.map { it.kind },
        )

        // Disabling avatar nameplates via Quick Prefs prunes AVATAR_NAMEPLATE immediately.
        coordinator.showAvatarNameplateLabels = false
        assertEquals(
            listOf(ProjectedWorldLabelKind.HOVER_TEXT),
            coordinator.projectedWorldLabels.value.map { it.kind },
        )

        coordinator.showAvatarNameplateLabels = true
        runUpdate(t0 + 2_000_000L)
        assertEquals(2, coordinator.projectedWorldLabels.value.size)

        // RLVa restriction (allowAvatarNameplateLabels = false) prunes AVATAR_NAMEPLATE immediately.
        coordinator.allowAvatarNameplateLabels = false
        assertEquals(
            listOf(ProjectedWorldLabelKind.HOVER_TEXT),
            coordinator.projectedWorldLabels.value.map { it.kind },
        )

        // Disabling hover text as well empties the list immediately.
        coordinator.showHoverTextLabels = false
        assertTrue(coordinator.projectedWorldLabels.value.isEmpty())
    }

    @Test
    fun `coordinator projects stereo mode using left eye pose and half viewport width`() {
        val store = SceneStore()
        // Object at (10, 0, 2) with scale.z = 1 -> hover anchor at (10, 0, 2.75)
        store.putForTest(
            SimObject(
                localId = 20L,
                fullId = UUID(5L, 20L),
                pcode = PCode.PRIM,
                position = Vec3(10f, 0f, 2f),
                scale = Vec3(1f, 1f, 1f),
                text = "Stereo Target",
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )
        val monoPose = CameraPose(eye = Vec3(0f, 5f, 2.75f), center = Vec3(10f, 5f, 2.75f), up = Vec3(0f, 0f, 1f))
        val leftEyePose = CameraPose(eye = Vec3(0f, 0f, 2.75f), center = Vec3(10f, 0f, 2.75f), up = Vec3(0f, 0f, 1f))
        val rightEyePose = CameraPose(eye = Vec3(0f, -2f, 2.75f), center = Vec3(10f, -2f, 2.75f), up = Vec3(0f, 0f, 1f))
        val coordinator = SharedProjectedWorldLabelCoordinator()

        coordinator.update(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = monoPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = 3_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = true,
            lastStereoEyes = leftEyePose to rightEyePose,
        )

        val labels = coordinator.projectedWorldLabels.value
        assertEquals(1, labels.size)
        // Centered on the left eye half-viewport [0, 500] -> screenX ≈ 250f.
        assertEquals(250f, labels[0].screenX, 0.5f)
        assertEquals(1000f, labels[0].screenY, 0.5f)
    }

    @Test
    fun `coordinator clears labels on destroyed, cubemap capture, non-positive viewport, and reset`() {
        val store = SceneStore()
        store.putForTest(
            SimObject(
                localId = 30L,
                fullId = UUID(6L, 30L),
                pcode = PCode.PRIM,
                position = Vec3(10f, 0f, 2f),
                text = "Visible Sign",
                textColor = SimObject.DEFAULT_TEXT_COLOR,
            ),
        )
        val pose = CameraPose(eye = Vec3(0f, 0f, 2f), center = Vec3(10f, 0f, 2f), up = Vec3(0f, 0f, 1f))
        val coordinator = SharedProjectedWorldLabelCoordinator()
        var now = 4_000_000_000L

        fun runUpdate(
            destroyed: Boolean = false,
            cubemapPoseOverride: CameraPose? = null,
            viewportWidth: Int = 1000,
            viewportHeight: Int = 2000,
        ) {
            coordinator.update(
                scene = store,
                selfAvatarId = null,
                knownNameProvider = { null },
                pose = pose,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 128f,
                selfLocalId = null,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                nowNanos = now,
                destroyed = destroyed,
                cubemapPoseOverride = cubemapPoseOverride,
                stereoPreviewEnabled = false,
                lastStereoEyes = null,
            )
        }

        // Initial projection
        runUpdate()
        assertEquals(1, coordinator.projectedWorldLabels.value.size)

        // destroyed = true clears labels immediately
        runUpdate(destroyed = true)
        assertTrue(coordinator.projectedWorldLabels.value.isEmpty())

        // Re-populate after throttle window
        now += WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS
        runUpdate()
        assertEquals(1, coordinator.projectedWorldLabels.value.size)

        // cubemapPoseOverride != null clears labels immediately
        runUpdate(cubemapPoseOverride = pose)
        assertTrue(coordinator.projectedWorldLabels.value.isEmpty())

        // Re-populate after throttle window
        now += WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS
        runUpdate()
        assertEquals(1, coordinator.projectedWorldLabels.value.size)

        // Non-positive viewport clears labels immediately
        runUpdate(viewportWidth = 0)
        assertTrue(coordinator.projectedWorldLabels.value.isEmpty())

        // Re-populate after throttle window, then verify reset() clears labels and throttle state
        now += WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS
        runUpdate()
        assertEquals(1, coordinator.projectedWorldLabels.value.size)

        coordinator.reset()
        assertTrue(coordinator.projectedWorldLabels.value.isEmpty())

        // Immediately after reset(), an update within MIN_UPDATE_INTERVAL_NANOS succeeds.
        now += 1_000_000L
        runUpdate()
        assertEquals(1, coordinator.projectedWorldLabels.value.size)
    }

    @Test
    fun `visible HUD prim hovertext projects with decoded RGBA color and hides when HUD hides or stereo preview enables`() {
        val store = SceneStore()
        val selfAv = SimObject(
            localId = 1L,
            fullId = UUID(1L, 1L),
            pcode = PCode.AVATAR,
            position = Vec3(0f, 0f, 2f),
        )
        val emeraldArgb = 0xFF2CE58B.toInt()
        val hudRoot = SimObject(
            localId = 500L,
            fullId = UUID(5L, 500L),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.3f, 0.15f),
            text = "HP: 100 / 100",
            textColor = emeraldArgb,
        )
        val bodyAttachment = SimObject(
            localId = 501L,
            fullId = UUID(5L, 501L),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = 2, // Skull (non-HUD)
            position = Vec3(0f, 0f, 0.2f),
            text = "Body Attachment Title",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        store.putForTest(selfAv)
        store.putForTest(hudRoot)
        store.putForTest(bodyAttachment)

        val hudPass = SharedHudPassCoordinator(
            scene = store,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2f },
            geometrySignature = { 0 },
        )
        val labelCoordinator = SharedProjectedWorldLabelCoordinator()
        val pose = CameraPose(eye = Vec3(0f, 0f, 2f), center = Vec3(10f, 0f, 2f), up = Vec3(0f, 0f, 1f))
        var visibleHudIds = listOf(500L)
        var now = 1_000_000_000L

        fun tick(stereo: Boolean = false, hideSelfAttachments: Boolean = true) {
            now += WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS
            labelCoordinator.update(
                scene = store,
                selfAvatarId = selfAv.fullId,
                knownNameProvider = { null },
                pose = pose,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 128f,
                selfLocalId = selfAv.localId,
                viewportWidth = 1000,
                viewportHeight = 1000,
                nowNanos = now,
                destroyed = false,
                cubemapPoseOverride = null,
                stereoPreviewEnabled = stereo,
                lastStereoEyes = null,
                hudHoverLabelsProvider = {
                    hudPass.projectedHoverLabels(visibleHudIds, { HudLayoutTransform() }, 1000, 1000)
                },
                hideSelfAttachments = hideSelfAttachments,
            )
        }

        // Visible HUD prim produces screen-space label with decoded RGBA color without duplicating HUD in world pass.
        tick(stereo = false)
        val labels = labelCoordinator.projectedWorldLabels.value
        assertEquals(1, labels.size)
        val hudLabel = labels[0]
        assertEquals(500L, hudLabel.localId)
        assertEquals(ProjectedWorldLabelKind.HOVER_TEXT, hudLabel.kind)
        assertEquals("HP: 100 / 100", hudLabel.text)
        assertEquals(emeraldArgb, hudLabel.textColorArgb)
        assertEquals(500f, hudLabel.screenX, 1f)
        assertTrue("Expected HUD hovertext above prim top edge", hudLabel.screenY in 0f..500f)

        // Turning on stereo preview hides HUD hovertext.
        tick(stereo = true)
        assertTrue("HUD hovertext must disappear in stereo preview", labelCoordinator.projectedWorldLabels.value.isEmpty())

        // Returning from stereo restores HUD hovertext.
        tick(stereo = false)
        assertEquals(1, labelCoordinator.projectedWorldLabels.value.size)

        // Hiding the HUD (e.g. during snapshot suppression) removes its hovertext.
        visibleHudIds = emptyList()
        tick(stereo = false)
        assertTrue("HUD hovertext must disappear when HUD is hidden", labelCoordinator.projectedWorldLabels.value.isEmpty())

        // Restoring HUD and disabling showHoverTextLabels hides HUD hovertext immediately.
        visibleHudIds = listOf(500L)
        tick(stereo = false)
        assertEquals(1, labelCoordinator.projectedWorldLabels.value.size)
        labelCoordinator.showHoverTextLabels = false
        assertTrue(labelCoordinator.projectedWorldLabels.value.isEmpty())
    }

    @Test
    fun `body attachment hovertext projects across body points and excludes all HUD points`() {
        val store = SceneStore()
        val residentId = UUID(7L, 1L)
        store.putForTest(
            SimObject(
                localId = 100L,
                fullId = residentId,
                pcode = PCode.AVATAR,
                position = Vec3(10f, 0f, 2f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )
        val bodyPoints = listOf(1, 2, 39, 40, 44, 55)
        for ((idx, point) in bodyPoints.withIndex()) {
            store.putForTest(
                SimObject(
                    localId = 200L + idx,
                    fullId = UUID(7L, 200L + idx),
                    parentId = 100L,
                    attachmentPoint = point,
                    pcode = PCode.PRIM,
                    position = Vec3(0f, 0f, 0.05f),
                    scale = Vec3(0.2f, 0.2f, 0.2f),
                    text = "Body #$point",
                    textColor = SimObject.DEFAULT_TEXT_COLOR,
                ),
            )
        }
        val hudPoints = (AttachmentPoint.HUD_CENTER_2..AttachmentPoint.HUD_BOTTOM_RIGHT).toList()
        for ((idx, point) in hudPoints.withIndex()) {
            store.putForTest(
                SimObject(
                    localId = 300L + idx,
                    fullId = UUID(7L, 300L + idx),
                    parentId = 100L,
                    attachmentPoint = point,
                    pcode = PCode.PRIM,
                    position = Vec3.ZERO,
                    scale = Vec3(0.2f, 0.2f, 0.2f),
                    text = "HUD #$point",
                    textColor = SimObject.DEFAULT_TEXT_COLOR,
                ),
            )
        }

        val pose = CameraPose(eye = Vec3(0f, 0f, 2f), center = Vec3(10f, 0f, 2f), up = Vec3(0f, 0f, 1f))
        val labels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1080,
            height = 2400,
            showHoverText = true,
            showAvatarNameplates = false,
            allowAvatarNames = false,
        )

        val projectedTexts = labels.map { it.text }.toSet()
        for (point in bodyPoints) {
            assertTrue("Expected body attachment point $point to project", "Body #$point" in projectedTexts)
        }
        for (point in hudPoints) {
            assertFalse("Expected HUD attachment point $point to be excluded", "HUD #$point" in projectedTexts)
        }
    }

    @Test
    fun `body attachment hovertext tracks avatarPoseProvider bone transforms and falls back to AvatarRig`() {
        val store = SceneStore()
        val avPos = Vec3(10f, 0f, 2f)
        val avRot = Quat.IDENTITY
        val ownerAv = SimObject(
            localId = 101L,
            fullId = UUID(8L, 1L),
            pcode = PCode.AVATAR,
            position = avPos,
            rotation = avRot,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val titler = SimObject(
            localId = 201L,
            fullId = UUID(8L, 2L),
            parentId = ownerAv.localId,
            attachmentPoint = 2, // Skull
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.25f),
            scale = Vec3(0.1f, 0.1f, 0.2f),
            text = "Roleplay Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        store.putForTest(ownerAv)
        store.putForTest(titler)

        val cameraPose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))

        // Fallback pose when avatarPoseProvider returns null matches AvatarRig.computePose(ownerAv.scale.z)
        val fallbackLabels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1000,
            height = 2000,
            showHoverText = true,
            showAvatarNameplates = false,
            allowAvatarNames = false,
        )
        assertEquals(1, fallbackLabels.size)

        val defaultRigPose = AvatarRig.computePose(ownerAv.scale.z)
        val (defBonePos, defBoneRot) = defaultRigPose.attachmentTransform(titler.attachmentPoint)
        val expectedDefWorld = avPos + avRot.rotate(defBonePos + defBoneRot.rotate(titler.position))
        val expectedDefAnchor = Vec3(expectedDefWorld.x, expectedDefWorld.y, expectedDefWorld.z + 0.1f + 0.25f)
        val expectedDefScreen = WorldLabelProjector.projectWorldPoint(
            worldPoint = expectedDefAnchor,
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1000,
            height = 2000,
        )!!
        assertEquals(expectedDefScreen.x, fallbackLabels[0].screenX, 0.5f)
        assertEquals(expectedDefScreen.y, fallbackLabels[0].screenY, 0.5f)

        // Elevated custom pose via avatarPoseProvider shifts projected screenY upward (smaller Y)
        val elevatedPose = AvatarRig.computePose(ownerAv.scale.z, hoverZ = 0.8f)
        val elevatedLabels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1000,
            height = 2000,
            showHoverText = true,
            showAvatarNameplates = false,
            allowAvatarNames = false,
            avatarPoseProvider = { id -> if (id == ownerAv.localId) elevatedPose else null },
        )
        assertEquals(1, elevatedLabels.size)
        assertTrue(
            "Elevated avatarPoseProvider must move projected label higher on screen (smaller Y)",
            elevatedLabels[0].screenY < fallbackLabels[0].screenY - 20f,
        )
    }

    @Test
    fun `multi-prim body attachment child prim applies relativeTransform to attachment bone`() {
        val store = SceneStore()
        val avPos = Vec3(10f, 0f, 2f)
        val avRot = Quat.IDENTITY
        val ownerAv = SimObject(
            localId = 102L,
            fullId = UUID(8L, 10L),
            pcode = PCode.AVATAR,
            position = avPos,
            rotation = avRot,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val attachRoot = SimObject(
            localId = 202L,
            fullId = UUID(8L, 11L),
            parentId = ownerAv.localId,
            attachmentPoint = 1, // Chest
            pcode = PCode.PRIM,
            position = Vec3(0f, 0.1f, 0.1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.2f, 0.2f, 0.2f),
        )
        val childPrim = SimObject(
            localId = 203L,
            fullId = UUID(8L, 12L),
            parentId = attachRoot.localId,
            pcode = PCode.PRIM,
            position = Vec3(0f, -0.6f, 0.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.2f, 0.2f, 0.4f),
            text = "Combat Meter Child",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        store.putForTest(ownerAv)
        store.putForTest(attachRoot)
        store.putForTest(childPrim)

        val pose = AvatarRig.computePose(ownerAv.scale.z)
        val cameraPose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val labels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1000,
            height = 2000,
            showHoverText = true,
            showAvatarNameplates = false,
            allowAvatarNames = false,
            avatarPoseProvider = { pose },
        )

        assertEquals(1, labels.size)
        assertEquals(childPrim.localId, labels[0].localId)

        val (bonePos, boneRot) = pose.attachmentTransform(attachRoot.attachmentPoint)
        val (relPos, _) = store.relativeTransform(childPrim, attachRoot)!!
        val expectedWorld = avPos + avRot.rotate(bonePos + boneRot.rotate(relPos))
        val expectedAnchor = Vec3(expectedWorld.x, expectedWorld.y, expectedWorld.z + 0.2f + 0.25f)
        val expectedScreen = WorldLabelProjector.projectWorldPoint(
            worldPoint = expectedAnchor,
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1000,
            height = 2000,
        )!!
        assertEquals(expectedScreen.x, labels[0].screenX, 0.5f)
        assertEquals(expectedScreen.y, labels[0].screenY, 0.5f)
    }

    @Test
    fun `derendering wearing avatar or attachment root suppresses worn body attachment hovertext`() {
        val store = SceneStore()
        val avId = UUID(8L, 20L)
        val rootId = UUID(8L, 21L)
        val childId = UUID(8L, 22L)
        val ownerAv = SimObject(
            localId = 103L,
            fullId = avId,
            pcode = PCode.AVATAR,
            position = Vec3(10f, 0f, 2f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val attachRoot = SimObject(
            localId = 204L,
            fullId = rootId,
            parentId = ownerAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.2f),
            text = "Root Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val attachChild = SimObject(
            localId = 205L,
            fullId = childId,
            parentId = attachRoot.localId,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.1f),
            text = "Child Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        store.putForTest(ownerAv)
        store.putForTest(attachRoot)
        store.putForTest(attachChild)

        val cameraPose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))

        // Baseline: both root and child hovertext project.
        val visible = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1000,
            height = 2000,
            showHoverText = true,
            showAvatarNameplates = false,
            allowAvatarNames = false,
        )
        assertEquals(setOf(204L, 205L), visible.map { it.localId }.toSet())

        // Derendering the wearing avatar suppresses both root and child attachment hovertext.
        val avatarDerendered = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1000,
            height = 2000,
            showHoverText = true,
            showAvatarNameplates = false,
            allowAvatarNames = false,
            derenderedIds = setOf(avId),
        )
        assertTrue("Derendered avatar must suppress worn attachment hovertext", avatarDerendered.isEmpty())

        // Derendering the attachment root suppresses both root and child hovertext.
        val rootDerendered = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1000,
            height = 2000,
            showHoverText = true,
            showAvatarNameplates = false,
            allowAvatarNames = false,
            derenderedIds = setOf(rootId),
        )
        assertTrue("Derendered attachment root must suppress root and child hovertext", rootDerendered.isEmpty())
    }

    @Test
    fun `local avatar worn attachment hovertext shows in third-person and hides in mouselook`() {
        val store = SceneStore()
        val selfUuid = UUID(8L, 30L)
        val otherUuid = UUID(8L, 31L)
        val selfAv = SimObject(
            localId = 1L,
            fullId = selfUuid,
            pcode = PCode.AVATAR,
            position = Vec3(8f, 0f, 2f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val otherAv = SimObject(
            localId = 2L,
            fullId = otherUuid,
            pcode = PCode.AVATAR,
            position = Vec3(12f, 0f, 2f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val selfTitler = SimObject(
            localId = 301L,
            fullId = UUID(8L, 32L),
            parentId = selfAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.2f),
            text = "My Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val otherTitler = SimObject(
            localId = 302L,
            fullId = UUID(8L, 33L),
            parentId = otherAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.2f),
            text = "Friend Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        store.putForTest(selfAv)
        store.putForTest(otherAv)
        store.putForTest(selfTitler)
        store.putForTest(otherTitler)

        val cameraPose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val coordinator = SharedProjectedWorldLabelCoordinator()
        coordinator.showAvatarNameplateLabels = false
        var now = 5_000_000_000L

        // Third-person (hideSelfAttachments = false): both self and friend titlers project.
        coordinator.update(
            scene = store,
            selfAvatarId = selfUuid,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = selfAv.localId,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = now,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarPoseProvider = { id -> AvatarRig.computePose(if (id == selfAv.localId) 1.8f else 1.8f) },
            hideSelfAttachments = false,
        )
        assertEquals(
            listOf(301L, 302L),
            coordinator.projectedWorldLabels.value.map { it.localId },
        )

        // Mouselook with hideSelfAttachments = true: self titler hides, friend titler remains.
        now += WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS
        coordinator.update(
            scene = store,
            selfAvatarId = selfUuid,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = selfAv.localId,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = now,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarPoseProvider = { id -> AvatarRig.computePose(if (id == selfAv.localId) 1.8f else 1.8f) },
            hideSelfAttachments = true,
        )
        assertEquals(
            listOf(302L),
            coordinator.projectedWorldLabels.value.map { it.localId },
        )
    }

    @Test
    fun `mouselook HIDE_HEAD_ONLY hides only head-region self attachment labels and error badges while preserving HIDE_ALL and SHOW_ALL`() {
        val store = SceneStore()
        val selfUuid = UUID(8L, 40L)
        val otherUuid = UUID(8L, 41L)
        val selfHeadUuid = UUID(8L, 42L)
        val selfHeadChildUuid = UUID(8L, 43L)
        val selfChestUuid = UUID(8L, 44L)
        val selfHandUuid = UUID(8L, 45L)
        val otherHeadUuid = UUID(8L, 46L)

        val selfAv = SimObject(
            localId = 1L,
            fullId = selfUuid,
            pcode = PCode.AVATAR,
            position = Vec3(8f, 0f, 2f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val otherAv = SimObject(
            localId = 2L,
            fullId = otherUuid,
            pcode = PCode.AVATAR,
            position = Vec3(12f, 0f, 2f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        // Head-region self attachment (Skull = 2) with child prim
        val selfHeadRoot = SimObject(
            localId = 401L,
            fullId = selfHeadUuid,
            parentId = selfAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.15f),
            text = "Self Head Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val selfHeadChild = SimObject(
            localId = 402L,
            fullId = selfHeadChildUuid,
            parentId = selfHeadRoot.localId,
            attachmentPoint = 0,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.05f),
            text = "Self Head Child",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        // Non-head self attachments (Chest = 1, Right Hand = 6)
        val selfChest = SimObject(
            localId = 403L,
            fullId = selfChestUuid,
            parentId = selfAv.localId,
            attachmentPoint = 1,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.1f),
            text = "Self Chest Badge",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val selfHand = SimObject(
            localId = 404L,
            fullId = selfHandUuid,
            parentId = selfAv.localId,
            attachmentPoint = 6,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.1f),
            text = "Self Hand Tool",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        // Other avatar's head-region attachment (must remain visible in all self visibility modes)
        val otherHead = SimObject(
            localId = 405L,
            fullId = otherHeadUuid,
            parentId = otherAv.localId,
            attachmentPoint = 11, // Mouth (head region)
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.15f),
            text = "Friend Mouth Label",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )

        store.putForTest(selfAv)
        store.putForTest(otherAv)
        store.putForTest(selfHeadRoot)
        store.putForTest(selfHeadChild)
        store.putForTest(selfChest)
        store.putForTest(selfHand)
        store.putForTest(otherHead)

        fun errorGroup(objectId: UUID, name: String): ScriptDebugObjectGroup = ScriptDebugObjectGroup(
            objectId = objectId,
            objectName = name,
            ownerId = selfUuid,
            position = Vec3(8f, 0f, 2f),
            entries = listOf(
                ScriptDebugEntry(
                    id = 1L,
                    objectId = objectId,
                    objectName = name,
                    ownerId = selfUuid,
                    position = Vec3(8f, 0f, 2f),
                    message = "Script run-time error",
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
            unreadCount = 1,
            lastTimestampMs = 1_700_000_000_000L,
        )

        val scriptErrorGroups = listOf(
            errorGroup(selfHeadUuid, "Self Head Titler"),
            errorGroup(selfHeadChildUuid, "Self Head Child"),
            errorGroup(selfChestUuid, "Self Chest Badge"),
            errorGroup(selfHandUuid, "Self Hand Tool"),
            errorGroup(otherHeadUuid, "Friend Mouth Label"),
        )

        val cameraPose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val coordinator = SharedProjectedWorldLabelCoordinator()
        coordinator.showAvatarNameplateLabels = false
        var now = 6_000_000_000L

        fun updateCoordinator(hideSelfAttachments: Boolean, hideSelfHeadOnly: Boolean) {
            now += WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS
            coordinator.update(
                scene = store,
                selfAvatarId = selfUuid,
                knownNameProvider = { null },
                pose = cameraPose,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 128f,
                selfLocalId = selfAv.localId,
                viewportWidth = 1000,
                viewportHeight = 2000,
                nowNanos = now,
                destroyed = false,
                cubemapPoseOverride = null,
                stereoPreviewEnabled = false,
                lastStereoEyes = null,
                avatarPoseProvider = { AvatarRig.computePose(1.8f) },
                hideSelfAttachments = hideSelfAttachments,
                hideSelfHeadOnly = hideSelfHeadOnly,
                scriptDebugGroups = scriptErrorGroups,
            )
        }

        // SHOW_ALL: all self (head + body) and friend hovertext labels and script error badges render.
        updateCoordinator(hideSelfAttachments = false, hideSelfHeadOnly = false)
        assertEquals(
            setOf(401L, 402L, 403L, 404L, 405L),
            coordinator.projectedWorldLabels.value.map { it.localId }.toSet(),
        )
        assertEquals(
            setOf(selfHeadUuid, selfHeadChildUuid, selfChestUuid, selfHandUuid, otherHeadUuid),
            coordinator.projectedScriptErrorBadges.value.map { it.objectId }.toSet(),
        )

        // HIDE_HEAD_ONLY: head-region self attachments (root + child) hide; body self attachments and friend head attachment render.
        updateCoordinator(hideSelfAttachments = true, hideSelfHeadOnly = true)
        assertEquals(
            setOf(403L, 404L, 405L),
            coordinator.projectedWorldLabels.value.map { it.localId }.toSet(),
        )
        assertEquals(
            setOf(selfChestUuid, selfHandUuid, otherHeadUuid),
            coordinator.projectedScriptErrorBadges.value.map { it.objectId }.toSet(),
        )

        // HIDE_ALL: all self attachments hide; only friend attachment renders.
        updateCoordinator(hideSelfAttachments = true, hideSelfHeadOnly = false)
        assertEquals(
            setOf(405L),
            coordinator.projectedWorldLabels.value.map { it.localId }.toSet(),
        )
        assertEquals(
            setOf(otherHeadUuid),
            coordinator.projectedScriptErrorBadges.value.map { it.objectId }.toSet(),
        )
    }

    @Test
    fun `mouselook HIDE_HEAD_ONLY hides chat bubbles, hover text, and script error badges on rigged-head linksets worn on non-head slots`() {
        val store = SceneStore()
        val selfUuid = UUID(9L, 40L)
        val otherUuid = UUID(9L, 41L)
        val headMeshId = UUID(9L, 99L)
        val selfRiggedHeadRootUuid = UUID(9L, 42L)
        val selfRiggedHeadChildUuid = UUID(9L, 43L)
        val selfChestUuid = UUID(9L, 44L)
        val otherRiggedHeadUuid = UUID(9L, 45L)

        val selfAv = SimObject(
            localId = 1L,
            fullId = selfUuid,
            pcode = PCode.AVATAR,
            position = Vec3(8f, 0f, 2f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val otherAv = SimObject(
            localId = 2L,
            fullId = otherUuid,
            pcode = PCode.AVATAR,
            position = Vec3(12f, 0f, 2f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        // Self rigged mesh head linkset worn on Avatar Center (non-head slot 40) + unrigged sibling child.
        val selfRiggedHeadRoot = SimObject(
            localId = 501L,
            fullId = selfRiggedHeadRootUuid,
            parentId = selfAv.localId,
            attachmentPoint = 40,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.15f),
            sculpt = SculptInfo(assetId = headMeshId, type = 5),
            text = "Rigged Head Root Hover",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val selfRiggedHeadChild = SimObject(
            localId = 502L,
            fullId = selfRiggedHeadChildUuid,
            parentId = selfRiggedHeadRoot.localId,
            attachmentPoint = 0,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.05f),
            text = "Rigged Head Child Hover",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        // Self non-head body attachment on Chest (slot 1) must stay visible.
        val selfChest = SimObject(
            localId = 503L,
            fullId = selfChestUuid,
            parentId = selfAv.localId,
            attachmentPoint = 1,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.1f),
            text = "Chest Gadget Hover",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        // Other avatar's rigged mesh head on Avatar Center (slot 40) must stay visible.
        val otherRiggedHead = SimObject(
            localId = 504L,
            fullId = otherRiggedHeadUuid,
            parentId = otherAv.localId,
            attachmentPoint = 40,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.15f),
            sculpt = SculptInfo(assetId = headMeshId, type = 5),
            text = "Friend Rigged Head Hover",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )

        store.putForTest(selfAv)
        store.putForTest(otherAv)
        store.putForTest(selfRiggedHeadRoot)
        store.putForTest(selfRiggedHeadChild)
        store.putForTest(selfChest)
        store.putForTest(otherRiggedHead)

        val nowMs = 1_700_000_010_000L
        val utterances = mapOf(
            selfRiggedHeadRootUuid to listOf(
                OverheadChatUtterance(1L, selfRiggedHeadRootUuid, "Rigged Head", null, true, "Head root chat", ChatType.NORMAL, nowMs - 1_000L),
            ),
            selfRiggedHeadChildUuid to listOf(
                OverheadChatUtterance(2L, selfRiggedHeadChildUuid, "Head Child", null, true, "Head child chat", ChatType.NORMAL, nowMs - 1_000L),
            ),
            selfChestUuid to listOf(
                OverheadChatUtterance(3L, selfChestUuid, "Chest Gadget", null, true, "Chest chat", ChatType.NORMAL, nowMs - 1_000L),
            ),
            otherRiggedHeadUuid to listOf(
                OverheadChatUtterance(4L, otherRiggedHeadUuid, "Friend Head", null, true, "Friend chat", ChatType.NORMAL, nowMs - 1_000L),
            ),
        )

        fun errorGroup(objectId: UUID, name: String): ScriptDebugObjectGroup = ScriptDebugObjectGroup(
            objectId = objectId,
            objectName = name,
            ownerId = selfUuid,
            position = Vec3(8f, 0f, 2f),
            entries = listOf(
                ScriptDebugEntry(
                    id = 1L,
                    objectId = objectId,
                    objectName = name,
                    ownerId = selfUuid,
                    position = Vec3(8f, 0f, 2f),
                    message = "Script run-time error",
                    timestampMs = nowMs,
                ),
            ),
            unreadCount = 1,
            lastTimestampMs = nowMs,
        )

        val scriptErrorGroups = listOf(
            errorGroup(selfRiggedHeadRootUuid, "Rigged Head Root"),
            errorGroup(selfRiggedHeadChildUuid, "Rigged Head Child"),
            errorGroup(selfChestUuid, "Chest Gadget"),
            errorGroup(otherRiggedHeadUuid, "Friend Rigged Head"),
        )

        val snapshot = MouselookSelfVisibilitySnapshot.resolve(
            scene = store,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = selfAv.localId,
            selfAvatarId = selfUuid,
            isHeadRiggedMesh = { it == headMeshId },
        )

        val cameraPose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val coordinator = SharedProjectedWorldLabelCoordinator()
        coordinator.showAvatarNameplateLabels = false
        coordinator.showChatBubbleLabels = true
        coordinator.allowChatBubbleLabels = true
        coordinator.showObjectChatBubbleLabels = true

        coordinator.update(
            scene = store,
            selfAvatarId = selfUuid,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = selfAv.localId,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = 8_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarPoseProvider = { AvatarRig.computePose(1.8f) },
            hideSelfAttachments = true,
            hideSelfHeadOnly = true,
            scriptDebugGroups = scriptErrorGroups,
            overheadChatUtterances = utterances,
            nowMs = nowMs,
            mouselookSelfVisibility = snapshot,
        )

        val hoverIds = coordinator.projectedWorldLabels.value
            .filter { it.kind == ProjectedWorldLabelKind.HOVER_TEXT }
            .map { it.localId }
            .toSet()
        val bubbleIds = coordinator.projectedWorldLabels.value
            .filter { it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE }
            .map { it.localId }
            .toSet()
        val badgeIds = coordinator.projectedScriptErrorBadges.value
            .map { it.objectId }
            .toSet()

        assertEquals(setOf(503L, 504L), hoverIds)
        assertEquals(setOf(503L, 504L), bubbleIds)
        assertEquals(setOf(selfChestUuid, otherRiggedHeadUuid), badgeIds)
    }

    private fun compositeSrgbOverOpaque(fg: Color, bg: Color): Color {
        val a = fg.alpha.coerceIn(0f, 1f)
        val inv = 1f - a
        return Color(
            red = fg.red * a + bg.red * inv,
            green = fg.green * a + bg.green * inv,
            blue = fg.blue * a + bg.blue * inv,
            alpha = 1f,
        )
    }

    @Test
    fun `resolveHoverTextColor enforces WCAG AA contrast across all palettes for white, black, saturated, and low-alpha inputs`() {
        val testColors = listOf(
            "default_white" to SimObject.DEFAULT_TEXT_COLOR,
            "pure_black" to 0xFF000000.toInt(),
            "saturated_red" to 0xFFFF0000.toInt(),
            "saturated_green" to 0xFF00FF00.toInt(),
            "saturated_blue" to 0xFF0000FF.toInt(),
            "saturated_yellow" to 0xFFFFFF00.toInt(),
            "saturated_cyan" to 0xFF00FFFF.toInt(),
            "saturated_magenta" to 0xFFFF00FF.toInt(),
            "vendor_gold" to 0xFFFFC640.toInt(),
            "low_alpha_white" to 0x10FFFFFF,
            "low_alpha_black" to 0x10000000,
            "low_alpha_gold" to 0x20FFC640,
            "min_nonzero_alpha_white" to 0x01FFFFFF,
        )

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette)
            val pillFill = cs.surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA)
            val bgOverBlack = compositeSrgbOverOpaque(pillFill, Color.Black)
            val bgOverWhite = compositeSrgbOverOpaque(pillFill, Color.White)

            for ((label, argb) in testColors) {
                val resolved = resolveHoverTextColor(argb, pillFill)
                assertTrue(
                    "Palette '${palette.key}' color '$label' must stay visible (alpha > 0)",
                    resolved.alpha > 0f,
                )
                val effectiveOverBlack = compositeSrgbOverOpaque(resolved, bgOverBlack)
                val effectiveOverWhite = compositeSrgbOverOpaque(resolved, bgOverWhite)
                val ratioBlack = ColorContrast.contrastRatio(effectiveOverBlack, bgOverBlack)
                val ratioWhite = ColorContrast.contrastRatio(effectiveOverWhite, bgOverWhite)

                assertTrue(
                    "Palette '${palette.key}' color '$label' over black scene bleed had contrast $ratioBlack (< ${ColorContrast.WCAG_AA_TEXT})",
                    ratioBlack >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Palette '${palette.key}' color '$label' over white scene bleed had contrast $ratioWhite (< ${ColorContrast.WCAG_AA_TEXT})",
                    ratioWhite >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun `resolveHoverTextColor preserves zero-alpha invisibility and untouched high-contrast colors`() {
        val darkPill = buildLinkpointColorScheme(Palettes.byKey("ink")).surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA)
        val lightPill = buildLinkpointColorScheme(Palettes.byKey("retro_os")).surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA)

        assertEquals(0f, resolveHoverTextColor(0x00FFFFFF, darkPill).alpha, 0f)
        assertEquals(0f, resolveHoverTextColor(0x00000000, lightPill).alpha, 0f)

        // Default white on dark Ink Terminal pill already exceeds 4.5:1 and remains pure white.
        val whiteOnDark = resolveHoverTextColor(SimObject.DEFAULT_TEXT_COLOR, darkPill)
        assertEquals(Color.White, whiteOnDark)

        // Pure black on light Retro OS pill already exceeds 4.5:1 and remains pure black.
        val blackOnLight = resolveHoverTextColor(0xFF000000.toInt(), lightPill)
        assertEquals(Color.Black, blackOnLight)

        // Saturated cyan on light pill is darkened while preserving its blue/green dominance over red.
        val cyanOnLight = resolveHoverTextColor(0xFF00FFFF.toInt(), lightPill)
        assertTrue("Adjusted cyan should keep blue/green channels above red", cyanOnLight.blue > cyanOnLight.red && cyanOnLight.green > cyanOnLight.red)
    }

    @Test
    fun `formatDistanceMeters uses active locale for German, French, Arabic, and default locale`() {
        val arLocale = Locale.forLanguageTag("ar")
        val arEgLocale = Locale.forLanguageTag("ar-EG")

        assertEquals("10.5 m", WorldLabelProjector.formatDistanceMeters(10.5f, Locale.US))
        assertEquals("10,5 m", WorldLabelProjector.formatDistanceMeters(10.5f, Locale.GERMANY))
        assertEquals("10,5 m", WorldLabelProjector.formatDistanceMeters(10.5f, Locale.FRANCE))
        assertEquals("0,0 m", WorldLabelProjector.formatDistanceMeters(-3.2f, Locale.GERMANY))
        assertEquals(String.format(arLocale, "%.1f m", 10.5f), WorldLabelProjector.formatDistanceMeters(10.5f, arLocale))
        assertEquals(String.format(arEgLocale, "%.1f m", 10.5f), WorldLabelProjector.formatDistanceMeters(10.5f, arEgLocale))

        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("12,3 m", WorldLabelProjector.formatDistanceMeters(12.3f))
            Locale.setDefault(Locale.FRANCE)
            assertEquals("12,3 m", WorldLabelProjector.formatDistanceMeters(12.3f))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `HoverTextColorCache matches resolveHoverTextColor across all palettes and serves cache hits`() {
        val testColors = listOf(
            SimObject.DEFAULT_TEXT_COLOR,
            0xFF000000.toInt(),
            0xFFFF0000.toInt(),
            0xFF00FF00.toInt(),
            0xFF0000FF.toInt(),
            0xFFFFFF00.toInt(),
            0xFF00FFFF.toInt(),
            0xFFFF00FF.toInt(),
            0xFFFFC640.toInt(),
            0x10FFFFFF,
            0x10000000,
            0x20FFC640,
            0x01FFFFFF,
        )

        for (palette in Palettes.ALL) {
            val pillFill = buildLinkpointColorScheme(palette).surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA)
            var misses = 0
            val cache = HoverTextColorCache(pillFill = pillFill) { argb, fill ->
                misses++
                resolveHoverTextColor(argb, fill)
            }

            // First pass populates the cache and must match resolveHoverTextColor exactly.
            for (argb in testColors) {
                assertEquals(
                    "Palette '${palette.key}' first lookup mismatch for 0x${Integer.toHexString(argb)}",
                    resolveHoverTextColor(argb, pillFill),
                    cache.resolve(argb),
                )
            }
            assertEquals(testColors.size, misses)
            assertEquals(testColors.size, cache.size)

            // Second pass must hit the cache with zero additional resolver invocations.
            for (argb in testColors) {
                assertEquals(
                    "Palette '${palette.key}' cached lookup mismatch for 0x${Integer.toHexString(argb)}",
                    resolveHoverTextColor(argb, pillFill),
                    cache.resolve(argb),
                )
            }
            assertEquals(testColors.size, misses)
        }
    }

    @Test
    fun `HoverTextColorCache preserves zero-alpha transparency without consuming cache entries`() {
        val darkPill = buildLinkpointColorScheme(Palettes.byKey("ink")).surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA)
        var misses = 0
        val cache = HoverTextColorCache(pillFill = darkPill) { argb, fill ->
            misses++
            resolveHoverTextColor(argb, fill)
        }

        assertEquals(Color.Transparent, cache.resolve(0x00FFFFFF))
        assertEquals(Color.Transparent, cache.resolve(0x00000000))
        assertEquals(Color.Transparent, cache.resolve(0x00123456))
        assertEquals(0, misses)
        assertEquals(0, cache.size)
    }

    @Test
    fun `HoverTextColorCache enforces bounded LRU eviction under animated colors`() {
        val darkPill = buildLinkpointColorScheme(Palettes.byKey("ink")).surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA)
        var misses = 0
        val smallCache = HoverTextColorCache(pillFill = darkPill, maxEntries = 4) { argb, fill ->
            misses++
            resolveHoverTextColor(argb, fill)
        }

        val c1 = 0xFFFF0001.toInt()
        val c2 = 0xFFFF0002.toInt()
        val c3 = 0xFFFF0003.toInt()
        val c4 = 0xFFFF0004.toInt()
        val c5 = 0xFFFF0005.toInt()

        val _ = smallCache.resolve(c1)
        val _ = smallCache.resolve(c2)
        val _ = smallCache.resolve(c3)
        val _ = smallCache.resolve(c4)
        assertEquals(4, smallCache.size)
        assertEquals(4, misses)

        // Touch c1 so c2 becomes the least-recently-used entry.
        assertEquals(resolveHoverTextColor(c1, darkPill), smallCache.resolve(c1))
        assertEquals(4, misses)

        // Inserting c5 must evict c2 while keeping c1 resident.
        val _ = smallCache.resolve(c5)
        assertEquals(4, smallCache.size)
        assertEquals(5, misses)

        // c1 is still a cache hit.
        assertEquals(resolveHoverTextColor(c1, darkPill), smallCache.resolve(c1))
        assertEquals(5, misses)

        // c2 was evicted and must re-invoke the resolver.
        assertEquals(resolveHoverTextColor(c2, darkPill), smallCache.resolve(c2))
        assertEquals(6, misses)
        assertEquals(4, smallCache.size)

        // Default cache capacity stays bounded under 500 distinct animated colors.
        val defaultCache = HoverTextColorCache(pillFill = darkPill)
        for (i in 0 until 500) {
            val animatedArgb = (0xFF shl 24) or (i * 0x000103)
            val _ = defaultCache.resolve(animatedArgb)
        }
        assertEquals(HOVER_TEXT_COLOR_CACHE_MAX_ENTRIES, defaultCache.size)
    }

    @Test
    fun `HoverTextColorCache resolves distinct contrast colors for different theme pillFills`() {
        val darkPill = buildLinkpointColorScheme(Palettes.byKey("ink")).surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA)
        val lightPill = buildLinkpointColorScheme(Palettes.byKey("retro_os")).surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA)

        val darkCache = HoverTextColorCache(pillFill = darkPill)
        val lightCache = HoverTextColorCache(pillFill = lightPill)

        val cyanArgb = 0xFF00FFFF.toInt()
        val darkResolved = darkCache.resolve(cyanArgb)
        val lightResolved = lightCache.resolve(cyanArgb)

        assertEquals(resolveHoverTextColor(cyanArgb, darkPill), darkResolved)
        assertEquals(resolveHoverTextColor(cyanArgb, lightPill), lightResolved)
        assertNotEquals(
            "Theme switch to a new pillFill must produce a distinct contrast-adjusted color",
            darkResolved,
            lightResolved,
        )
    }

    @Test
    fun `projected label text measurer cache size has headroom beyond 32 two-line avatar nameplates`() {
        assertTrue(
            "PROJECTED_LABEL_TEXT_CACHE_SIZE must be at least 128",
            PROJECTED_LABEL_TEXT_CACHE_SIZE >= 128,
        )
        assertTrue(
            "PROJECTED_LABEL_TEXT_CACHE_SIZE must exceed two layouts per MAX_VISIBLE_LABELS",
            PROJECTED_LABEL_TEXT_CACHE_SIZE > WorldLabelProjector.MAX_VISIBLE_LABELS * 2,
        )
    }

    @Test
    fun `HoverTextColorCache avoids repeated contrast math across 32-label frames`() {
        val lightPill = buildLinkpointColorScheme(Palettes.byKey("retro_os")).surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA)
        val frameColors = IntArray(WorldLabelProjector.MAX_VISIBLE_LABELS) { i ->
            val alpha = 0x18 + (i * 5)
            val r = (i * 73) and 0xFF
            val g = (i * 151) and 0xFF
            val b = (i * 211) and 0xFF
            (alpha shl 24) or (r shl 16) or (g shl 8) or b
        }

        val frames = 120
        var uncachedCalls = 0
        var uncachedChecksum = 0L
        repeat(frames) {
            for (argb in frameColors) {
                uncachedCalls++
                uncachedChecksum += resolveHoverTextColor(argb, lightPill).value.toLong()
            }
        }

        var cachedResolverCalls = 0
        val cache = HoverTextColorCache(pillFill = lightPill) { argb, fill ->
            cachedResolverCalls++
            resolveHoverTextColor(argb, fill)
        }
        var cachedChecksum = 0L
        repeat(frames) {
            for (argb in frameColors) {
                cachedChecksum += cache.resolve(argb).value.toLong()
            }
        }

        assertEquals("Cached frames must produce identical colors to uncached frames", uncachedChecksum, cachedChecksum)
        assertEquals(frames * frameColors.size, uncachedCalls)
        assertEquals(frameColors.size, cachedResolverCalls)
        assertTrue(
            "Expected cached resolver calls ($cachedResolverCalls) to be far fewer than uncached ($uncachedCalls)",
            cachedResolverCalls < uncachedCalls,
        )
    }

    @Test
    fun `avatar nameplate projection combines Grid Hover and Shape Hover with clamping`() {
        val store = SceneStore()
        val remoteId = UUID(9L, 99L)
        val hoverSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_HOVER }
        val avatarPos = Vec3(10f, 0f, 2f)
        val avatarHeight = 1.8f
        store.putForTest(
            SimObject(
                localId = 200L,
                fullId = remoteId,
                pcode = PCode.AVATAR,
                position = avatarPos,
                scale = Vec3(0.5f, 0.5f, avatarHeight),
            ),
        )

        val pose = CameraPose(eye = Vec3(0f, 0f, 3f), center = Vec3(10f, 0f, 3f), up = Vec3(0f, 0f, 1f))
        fun projectNameplateY(): Float = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { "Hover Resident" },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
        ).single().screenY

        val neutralParams = VisualParams.defaultParams()
        fun baselineScreenYForPureGridHover(gridHoverZ: Float): Float {
            val _ = store.applyAvatarAppearance(
                avatarId = remoteId,
                textureEntryBytes = ByteArray(0),
                visualParams = neutralParams,
                appearanceVersion = 100,
                cofVersion = 100,
                hoverHeight = Vec3(0f, 0f, gridHoverZ),
            )
            return projectNameplateY()
        }

        val neutralY = baselineScreenYForPureGridHover(0f)

        // Shape Hover only (Grid Hover = 0) must project identically to an equivalent pure Grid Hover.
        val shapeParams = VisualParams.writeSlider(neutralParams, hoverSpec, 0.75f)
        val shapeHoverZ = VisualParams.hoverHeightZ(shapeParams)
        val expectedShapeOnlyY = baselineScreenYForPureGridHover(shapeHoverZ)
        val _ = store.applyAvatarAppearance(
            avatarId = remoteId,
            textureEntryBytes = ByteArray(0),
            visualParams = shapeParams,
            appearanceVersion = 101,
            cofVersion = 101,
            hoverHeight = Vec3.ZERO,
        )
        val actualShapeOnlyY = projectNameplateY()
        assertTrue("Positive Shape Hover must raise nameplate (smaller screenY)", actualShapeOnlyY < neutralY)
        assertEquals(expectedShapeOnlyY, actualShapeOnlyY, 0.5f)

        // Grid Hover + Shape Hover combined additively.
        val expectedCombinedY = baselineScreenYForPureGridHover(0.35f + shapeHoverZ)
        val _ = store.applyAvatarAppearance(
            avatarId = remoteId,
            textureEntryBytes = ByteArray(0),
            visualParams = shapeParams,
            appearanceVersion = 102,
            cofVersion = 102,
            hoverHeight = Vec3(0f, 0f, 0.35f),
        )
        assertEquals(expectedCombinedY, projectNameplateY(), 0.5f)

        // Clamped to +2.0f when Grid Hover + Shape Hover exceeds +2.0m.
        val expectedClampedY = baselineScreenYForPureGridHover(2.0f)
        val maxShapeParams = VisualParams.writeSlider(neutralParams, hoverSpec, 1.0f)
        val _ = store.applyAvatarAppearance(
            avatarId = remoteId,
            textureEntryBytes = ByteArray(0),
            visualParams = maxShapeParams,
            appearanceVersion = 103,
            cofVersion = 103,
            hoverHeight = Vec3(0f, 0f, 1.50f),
        )
        assertEquals(expectedClampedY, projectNameplateY(), 0.5f)
    }

    @Test
    fun `computeChatBubbleAlpha holds opaque then fades linearly and expires cleanly`() {
        // 12s duration -> 2s fade window (10s..12s)
        assertEquals(1f, WorldLabelProjector.computeChatBubbleAlpha(ageMs = 0L, durationMs = 12_000L), 0.001f)
        assertEquals(1f, WorldLabelProjector.computeChatBubbleAlpha(ageMs = 9_999L, durationMs = 12_000L), 0.001f)
        assertEquals(1f, WorldLabelProjector.computeChatBubbleAlpha(ageMs = 10_000L, durationMs = 12_000L), 0.001f)
        assertEquals(0.5f, WorldLabelProjector.computeChatBubbleAlpha(ageMs = 11_000L, durationMs = 12_000L), 0.01f)
        assertEquals(0f, WorldLabelProjector.computeChatBubbleAlpha(ageMs = 12_000L, durationMs = 12_000L), 0.001f)
        assertEquals(0f, WorldLabelProjector.computeChatBubbleAlpha(ageMs = 15_000L, durationMs = 12_000L), 0.001f)

        // 5s duration -> fade window is floor(5000 / 3) = 1666ms
        assertEquals(1f, WorldLabelProjector.computeChatBubbleAlpha(ageMs = 3_000L, durationMs = 5_000L), 0.001f)
        val midFade5s = WorldLabelProjector.computeChatBubbleAlpha(ageMs = 4_167L, durationMs = 5_000L)
        assertTrue("5s bubble should be partially faded near end: $midFade5s", midFade5s in 0.4f..0.6f)
        assertEquals(0f, WorldLabelProjector.computeChatBubbleAlpha(ageMs = 5_000L, durationMs = 5_000L), 0.001f)
    }

    @Test
    fun `projectLabels projects chat bubbles above avatar head with distance culling, line caps, and RLVa shownames isolation`() {
        val store = SceneStore()
        val selfId = UUID(1L, 1L)
        val closeAvId = UUID(1L, 2L)
        val midAvId = UUID(1L, 3L)
        val farAvId = UUID(1L, 4L)
        val objId = UUID(2L, 10L)

        store.putForTest(
            SimObject(
                localId = 1L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(0f, 0f, 2f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )
        // 8m away: within whisper (10m), normal (20m), and shout (40m)
        store.putForTest(
            SimObject(
                localId = 2L,
                fullId = closeAvId,
                pcode = PCode.AVATAR,
                position = Vec3(8f, 0f, 2f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )
        // 15m away: outside whisper (10m) but inside normal (20m)
        store.putForTest(
            SimObject(
                localId = 3L,
                fullId = midAvId,
                pcode = PCode.AVATAR,
                position = Vec3(15f, -1f, 2f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )
        // 30m away: outside normal (20m) but inside shout (40m)
        store.putForTest(
            SimObject(
                localId = 4L,
                fullId = farAvId,
                pcode = PCode.AVATAR,
                position = Vec3(30f, 1f, 2f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )
        // Speaking object at 6m
        store.putForTest(
            SimObject(
                localId = 10L,
                fullId = objId,
                pcode = PCode.PRIM,
                position = Vec3(6f, 1f, 2f),
                scale = Vec3(1f, 1f, 1f),
            ),
        )

        val nowMs = 20_000L
        val utterances = mapOf(
            closeAvId to listOf(
                OverheadChatUtterance(1L, closeAvId, "Maya Linden", null, false, "Line 1", ChatType.NORMAL, nowMs - 6_000L),
                OverheadChatUtterance(2L, closeAvId, "Maya Linden", null, false, "Line 2", ChatType.NORMAL, nowMs - 3_000L),
                OverheadChatUtterance(3L, closeAvId, "Maya Linden", null, false, "Line 3 " + "x".repeat(140), ChatType.WHISPER, nowMs - 1_000L),
            ),
            midAvId to listOf(
                OverheadChatUtterance(4L, midAvId, "Devon K.", null, false, "Too far to whisper", ChatType.WHISPER, nowMs - 1_000L),
            ),
            farAvId to listOf(
                OverheadChatUtterance(5L, farAvId, "Shouter", null, false, "Can you hear me?", ChatType.SHOUT, nowMs - 11_000L),
            ),
            objId to listOf(
                OverheadChatUtterance(6L, objId, "Fountain", null, true, "Splash!", ChatType.NORMAL, nowMs - 1_000L),
            ),
        )

        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val names = mapOf(closeAvId to "Maya Linden", midAvId to "Devon K.", farAvId to "Shouter")

        val labels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            nowNanos = 1_000_000L,
            showChatBubbles = true,
            allowChatBubbles = true,
            showObjectChatBubbles = false,
            chatBubbleFadeDurationMs = 12_000L,
            nowMs = nowMs,
            overheadChatUtterances = utterances,
        )

        val closeNameplate = labels.first { it.localId == 2L && it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE }
        val closeBubble = labels.first { it.localId == 2L && it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE }
        assertTrue(
            "Overhead chat bubble (${closeBubble.screenY}) must project above avatar nameplate (${closeNameplate.screenY})",
            closeBubble.screenY < closeNameplate.screenY,
        )
        val bubbleLines = closeBubble.text.split("\n")
        assertEquals(2, bubbleLines.size)
        assertEquals("Line 2", bubbleLines[0])
        assertEquals(WorldLabelProjector.MAX_CHAT_BUBBLE_CHARS_PER_LINE, bubbleLines[1].length)
        assertTrue(bubbleLines[1].endsWith("…"))
        assertEquals(1f, closeBubble.alpha, 0.001f)

        // Whisper at 15m is culled.
        assertFalse(labels.any { it.localId == 3L && it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE })

        // Shout at 30m is included and partially faded at age 11s / 12s.
        val farBubble = labels.first { it.localId == 4L && it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE }
        assertEquals(0.5f, farBubble.alpha, 0.02f)

        // Object chat bubble is excluded while showObjectChatBubbles == false.
        assertFalse(labels.any { it.localId == 10L && it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE })

        // RLVa @shownames (allowAvatarNames = false) hides nameplates while keeping anonymous chat bubbles when allowChatBubbles = true.
        val rlvaShownamesLabels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = false,
            nowNanos = 1_000_000L,
            showChatBubbles = true,
            allowChatBubbles = true,
            showObjectChatBubbles = true,
            chatBubbleFadeDurationMs = 12_000L,
            nowMs = nowMs,
            overheadChatUtterances = utterances,
        )
        assertFalse(rlvaShownamesLabels.any { it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE })
        assertTrue(rlvaShownamesLabels.any { it.localId == 2L && it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE })
        assertTrue(rlvaShownamesLabels.any { it.localId == 10L && it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE })
    }

    @Test
    fun `SharedProjectedWorldLabelCoordinator prunes chat bubbles immediately on RLVa or PrivacyShield disable`() {
        val store = SceneStore()
        val avatarId = UUID(1L, 77L)
        store.putForTest(
            SimObject(
                localId = 7L,
                fullId = avatarId,
                pcode = PCode.AVATAR,
                position = Vec3(8f, 0f, 2f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )
        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val utterances = mapOf(
            avatarId to listOf(
                OverheadChatUtterance(1L, avatarId, "Maya Linden", null, false, "Hello plaza!", ChatType.NORMAL, 10_000L),
            ),
        )

        val coordinator = SharedProjectedWorldLabelCoordinator()
        coordinator.showHoverTextLabels = false
        coordinator.showAvatarNameplateLabels = true
        coordinator.allowAvatarNameplateLabels = true
        coordinator.showChatBubbleLabels = true
        coordinator.allowChatBubbleLabels = true
        coordinator.chatBubbleFadeDurationMs = 12_000L

        coordinator.update(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { "Maya Linden" },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 2400,
            nowNanos = 100_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            overheadChatUtterances = utterances,
            nowMs = 11_000L,
        )
        assertTrue(coordinator.projectedWorldLabels.value.any { it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE })
        assertTrue(coordinator.projectedWorldLabels.value.any { it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE })

        // RLVa @shownames disables nameplates immediately while keeping anonymous chat bubble.
        coordinator.allowAvatarNameplateLabels = false
        assertFalse(coordinator.projectedWorldLabels.value.any { it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE })
        assertTrue(coordinator.projectedWorldLabels.value.any { it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE })

        // RLVa @recvchat=n or Privacy Shield disables chat bubbles immediately without waiting for next frame.
        coordinator.allowChatBubbleLabels = false
        assertTrue(coordinator.projectedWorldLabels.value.isEmpty())
    }

    @Test
    fun `labelsChanged respects custom positionChangeThresholdPx`() {
        val base = listOf(
            ProjectedWorldLabel(
                localId = 10L,
                kind = ProjectedWorldLabelKind.HOVER_TEXT,
                text = "Vendor",
                textColorArgb = SimObject.DEFAULT_TEXT_COLOR,
                screenX = 500f,
                screenY = 800f,
                distanceMeters = 5f,
            ),
        )
        val shiftedBy1_5Px = listOf(base[0].copy(screenX = 501.5f))
        // Default threshold (0.75px) reports a change, while a 2.25px throttled threshold suppresses it.
        assertTrue(WorldLabelProjector.labelsChanged(base, shiftedBy1_5Px))
        assertFalse(WorldLabelProjector.labelsChanged(base, shiftedBy1_5Px, positionChangeThresholdPx = 2.25f))

        val shiftedBy2_5Px = listOf(base[0].copy(screenX = 502.5f))
        assertTrue(WorldLabelProjector.labelsChanged(base, shiftedBy2_5Px, positionChangeThresholdPx = 2.25f))
    }

    @Test
    fun `coordinator honors custom update interval label cap distance cutoff and pixel threshold`() {
        val store = SceneStore()
        for (i in 1..12) {
            store.putForTest(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID(8L, i.toLong()),
                    pcode = PCode.PRIM,
                    position = Vec3(4f + i * 2f, 0f, 2f),
                    text = "Sign #$i",
                    textColor = SimObject.DEFAULT_TEXT_COLOR,
                ),
            )
        }
        val pose = CameraPose(eye = Vec3(0f, 0f, 2f), center = Vec3(10f, 0f, 2f), up = Vec3(0f, 0f, 1f))
        val coordinator = SharedProjectedWorldLabelCoordinator()
        val customIntervalNs = 132_000_000L
        val t0 = 5_000_000_000L

        // Cap to 4 labels and 15m distance (objects at x=6, 8, 10, 12, 14 -> 5 within 15m, capped to 4).
        coordinator.update(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = t0,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            minUpdateIntervalNanos = customIntervalNs,
            maxLabels = 4,
            maxDistanceMeters = 15f,
            positionChangeThresholdPx = 3.0f,
        )
        assertEquals(listOf(1L, 2L, 3L, 4L), coordinator.projectedWorldLabels.value.map { it.localId })

        // Update after default 33ms but before custom 132ms interval: must be throttled even if cap increases.
        coordinator.update(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = t0 + WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            minUpdateIntervalNanos = customIntervalNs,
            maxLabels = 10,
            maxDistanceMeters = 15f,
            positionChangeThresholdPx = 3.0f,
        )
        assertEquals(4, coordinator.projectedWorldLabels.value.size)

        // Once custom 132ms interval elapses, distance cutoff (15m -> 5 objects) is applied with the new cap.
        coordinator.update(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = t0 + customIntervalNs,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            minUpdateIntervalNanos = customIntervalNs,
            maxLabels = 10,
            maxDistanceMeters = 15f,
            positionChangeThresholdPx = 3.0f,
        )
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), coordinator.projectedWorldLabels.value.map { it.localId })
        val snapshotBeforeMicroShift = coordinator.projectedWorldLabels.value

        // Slight camera lateral shift producing ~1-2px screen shift is suppressed under 10px threshold.
        val microShiftedPose = CameraPose(
            eye = Vec3(0f, 0.005f, 2f),
            center = Vec3(10f, 0.005f, 2f),
            up = Vec3(0f, 0f, 1f),
        )
        coordinator.update(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = microShiftedPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = t0 + customIntervalNs * 2,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            minUpdateIntervalNanos = customIntervalNs,
            maxLabels = 10,
            maxDistanceMeters = 15f,
            positionChangeThresholdPx = 10.0f,
        )
        assertEquals(snapshotBeforeMicroShift, coordinator.projectedWorldLabels.value)
    }

    @Test
    fun `projectLabels attaches X-Ray ARC severity and respects RLVa hidden names`() {
        val store = SceneStore()
        val selfId = UUID(1L, 1L)
        val heavyId = UUID(1L, 2L)
        val lightId = UUID(1L, 3L)

        store.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(8f, 0f, 2f)))
        store.putForTest(SimObject(localId = 2L, fullId = heavyId, pcode = PCode.AVATAR, position = Vec3(10f, -1f, 2f)))
        store.putForTest(SimObject(localId = 3L, fullId = lightId, pcode = PCode.AVATAR, position = Vec3(10f, 1f, 2f)))

        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val names = mapOf(heavyId to "Heavy Avatar", lightId to "Light Avatar")
        val reports = mapOf(
            2L to AvatarComplexityReport(heavyId, 2L, score = 145_000, attachmentCount = 8, triangleEstimate = 50_000, isJellyDoll = true),
            3L to AvatarComplexityReport(lightId, 3L, score = 25_000, attachmentCount = 2, triangleEstimate = 8_000, isJellyDoll = false),
        )

        // X-Ray enabled with names allowed (even when showAvatarNameplates = false).
        val xrayLabels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = false,
            allowAvatarNames = true,
            showComplexityXRay = true,
            avatarComplexityProvider = reports::get,
            maxAvatarComplexity = 100_000,
        )
        assertEquals(2, xrayLabels.size)
        val heavyLabel = xrayLabels.first { it.localId == 2L }
        assertEquals(heavyId, heavyLabel.avatarFullId)
        assertEquals("Heavy Avatar", heavyLabel.text)
        assertEquals(145_000, heavyLabel.arcScore)
        assertEquals(AvatarComplexitySeverity.JELLYDOLL, heavyLabel.complexitySeverity)
        assertTrue(heavyLabel.isJellyDoll)

        val lightLabel = xrayLabels.first { it.localId == 3L }
        assertEquals(25_000, lightLabel.arcScore)
        assertEquals(AvatarComplexitySeverity.LOW, lightLabel.complexitySeverity)
        assertFalse(lightLabel.isJellyDoll)

        // RLVa allowAvatarNames = false with X-Ray enabled: still projects ARC pills with empty name text.
        val rlvaHiddenLabels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = false,
            showComplexityXRay = true,
            avatarComplexityProvider = reports::get,
            maxAvatarComplexity = 100_000,
        )
        assertEquals(2, rlvaHiddenLabels.size)
        assertTrue("RLVa hidden names must never leak resident names into X-Ray labels", rlvaHiddenLabels.all { it.text.isEmpty() })
        assertEquals(145_000, rlvaHiddenLabels.first { it.localId == 2L }.arcScore)

        // Coordinator detects ARC score changes without needing screen-position movement.
        val coordinator = SharedProjectedWorldLabelCoordinator()
        coordinator.showHoverTextLabels = false
        coordinator.showAvatarNameplateLabels = false
        coordinator.showComplexityXRay = true
        val mutableReports = reports.toMutableMap()
        val t0 = 1_000_000_000L
        coordinator.update(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            viewportWidth = 1080,
            viewportHeight = 2400,
            nowNanos = t0,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarComplexityProvider = mutableReports::get,
            maxAvatarComplexity = 100_000,
        )
        assertEquals(25_000, coordinator.projectedWorldLabels.value.first { it.localId == 3L }.arcScore)

        mutableReports[3L] = AvatarComplexityReport(lightId, 3L, score = 88_000, attachmentCount = 5, triangleEstimate = 32_000, isJellyDoll = false)
        coordinator.update(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            viewportWidth = 1080,
            viewportHeight = 2400,
            nowNanos = t0 + 100_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarComplexityProvider = mutableReports::get,
            maxAvatarComplexity = 100_000,
        )
        val updatedLight = coordinator.projectedWorldLabels.value.first { it.localId == 3L }
        assertEquals(88_000, updatedLight.arcScore)
        assertEquals(AvatarComplexitySeverity.NEAR_LIMIT, updatedLight.complexitySeverity)
    }

    @Test
    fun `rigged non-animesh attachment hovertext and chat bubbles anchor to avatar and posed bounds ignoring slot and offsets`() {
        val store = SceneStore()
        val avPos = Vec3(12f, 2f, 4f)
        val av = SimObject(
            localId = 10L,
            fullId = UUID(11L, 10L),
            pcode = PCode.AVATAR,
            position = avPos,
            scale = Vec3(0.5f, 0.5f, 2.0f),
        )
        // Rigged mesh worn on Right Hand (slot 6) with large local offset and tiny raw scale.z.
        val riggedAttachId = UUID(11L, 20L)
        val riggedAttach = SimObject(
            localId = 20L,
            fullId = riggedAttachId,
            parentId = av.localId,
            attachmentPoint = 6,
            pcode = PCode.PRIM,
            position = Vec3(0f, 3.5f, -1.8f),
            scale = Vec3(0.1f, 0.1f, 0.1f),
            text = "Rigged Jacket",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        // Unrigged attachment on the same slot with the same offset must still follow bone + offset + raw scale.
        val unriggedAttachId = UUID(11L, 21L)
        val unriggedAttach = SimObject(
            localId = 21L,
            fullId = unriggedAttachId,
            parentId = av.localId,
            attachmentPoint = 6,
            pcode = PCode.PRIM,
            position = Vec3(0f, 3.5f, -1.8f),
            scale = Vec3(0.4f, 0.4f, 0.8f),
            text = "Unrigged Prop",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        store.putForTest(av)
        store.putForTest(riggedAttach)
        store.putForTest(unriggedAttach)

        val ownerPose = AvatarRig.computePose(av.scale.z)
        val cameraPose = CameraPose(eye = Vec3(0f, 2f, 5f), center = Vec3(12f, 2f, 5f), up = Vec3(0f, 0f, 1f))
        val nowMs = 1_700_000_020_000L
        val utterances = mapOf(
            riggedAttachId to listOf(
                OverheadChatUtterance(1L, riggedAttachId, "Rigged Jacket", null, true, "Rigged says hi", ChatType.NORMAL, nowMs - 500L),
            ),
            unriggedAttachId to listOf(
                OverheadChatUtterance(2L, unriggedAttachId, "Unrigged Prop", null, true, "Unrigged says hi", ChatType.NORMAL, nowMs - 500L),
            ),
        )
        val posedHalfExtents = Vec3(0.45f, 0.35f, 1.15f)

        val labels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1080,
            height = 1920,
            showHoverText = true,
            showAvatarNameplates = false,
            allowAvatarNames = false,
            nowNanos = 1_000_000_000L,
            avatarPoseProvider = { ownerPose },
            showChatBubbles = true,
            allowChatBubbles = true,
            showObjectChatBubbles = true,
            nowMs = nowMs,
            overheadChatUtterances = utterances,
            isRiggedProvider = { it.localId == riggedAttach.localId },
            riggedHalfExtentsProvider = { if (it.localId == riggedAttach.localId) posedHalfExtents else null },
        )

        val expectedRiggedHover = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(avPos.x, avPos.y, avPos.z + posedHalfExtents.z + 0.25f),
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        val expectedRiggedBubble = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(avPos.x, avPos.y, avPos.z + posedHalfExtents.z + 0.25f + 0.20f),
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!

        val riggedHover = labels.first { it.localId == riggedAttach.localId && it.kind == ProjectedWorldLabelKind.HOVER_TEXT }
        val riggedBubble = labels.first { it.localId == riggedAttach.localId && it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE }
        assertEquals(expectedRiggedHover.x, riggedHover.screenX, 0.5f)
        assertEquals(expectedRiggedHover.y, riggedHover.screenY, 0.5f)
        assertEquals(expectedRiggedBubble.x, riggedBubble.screenX, 0.5f)
        assertEquals(expectedRiggedBubble.y, riggedBubble.screenY, 0.5f)

        val (bonePos, boneRot) = ownerPose.attachmentTransform(unriggedAttach.attachmentPoint)
        val unriggedWorldPos = avPos + (bonePos + boneRot.rotate(unriggedAttach.position))
        val expectedUnriggedHover = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(unriggedWorldPos.x, unriggedWorldPos.y, unriggedWorldPos.z + 0.4f + 0.25f),
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        val unriggedHover = labels.first { it.localId == unriggedAttach.localId && it.kind == ProjectedWorldLabelKind.HOVER_TEXT }
        assertEquals(expectedUnriggedHover.x, unriggedHover.screenX, 0.5f)
        assertEquals(expectedUnriggedHover.y, unriggedHover.screenY, 0.5f)

        // Null posed-extents fallback uses ownerAv.scale.z * 0.5f (1.0f), not raw obj.scale.z * 0.5f (0.05f).
        val fallbackLabels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1080,
            height = 1920,
            showHoverText = true,
            showAvatarNameplates = false,
            allowAvatarNames = false,
            nowNanos = 1_000_000_000L,
            avatarPoseProvider = { ownerPose },
            isRiggedProvider = { it.localId == riggedAttach.localId },
            riggedHalfExtentsProvider = { null },
        )
        val expectedFallbackHover = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(avPos.x, avPos.y, avPos.z + (av.scale.z * 0.5f) + 0.25f),
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        val fallbackHover = fallbackLabels.first { it.localId == riggedAttach.localId && it.kind == ProjectedWorldLabelKind.HOVER_TEXT }
        assertEquals(expectedFallbackHover.x, fallbackHover.screenX, 0.5f)
        assertEquals(expectedFallbackHover.y, fallbackHover.screenY, 0.5f)
    }

    @Test
    fun `rigged worn and rezzed animesh children anchor to animesh root transform and posed bounds via coordinator`() {
        val store = SceneStore()
        val avPos = Vec3(12f, -1f, 4f)
        val av = SimObject(
            localId = 100L,
            fullId = UUID(12L, 100L),
            pcode = PCode.AVATAR,
            position = avPos,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val wornAnimeshRoot = SimObject(
            localId = 101L,
            fullId = UUID(12L, 101L),
            parentId = av.localId,
            attachmentPoint = 2, // Skull
            pcode = PCode.PRIM,
            isAnimesh = true,
            position = Vec3(0f, 0.3f, 0.2f),
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        // Rigged worn Animesh child prim with a large local offset that must be ignored in favor of attachRoot.position.
        val wornAnimeshChild = SimObject(
            localId = 102L,
            fullId = UUID(12L, 102L),
            parentId = wornAnimeshRoot.localId,
            attachmentPoint = 0,
            pcode = PCode.PRIM,
            position = Vec3(0f, 4.0f, -2.5f),
            scale = Vec3(0.6f, 0.6f, 0.6f),
            text = "Worn Animesh Child",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val rezzedAnimeshRootPos = Vec3(14f, 2f, 4f)
        val rezzedAnimeshRoot = SimObject(
            localId = 103L,
            fullId = UUID(12L, 103L),
            pcode = PCode.PRIM,
            isAnimesh = true,
            position = rezzedAnimeshRootPos,
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        val rezzedAnimeshChild = SimObject(
            localId = 104L,
            fullId = UUID(12L, 104L),
            parentId = rezzedAnimeshRoot.localId,
            pcode = PCode.PRIM,
            position = Vec3(0f, -3.0f, -1.5f),
            scale = Vec3(0.6f, 0.6f, 1.2f),
            text = "Rezzed Animesh Child",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        store.putForTest(av)
        store.putForTest(wornAnimeshRoot)
        store.putForTest(wornAnimeshChild)
        store.putForTest(rezzedAnimeshRoot)
        store.putForTest(rezzedAnimeshChild)

        val ownerPose = AvatarRig.computePose(av.scale.z)
        val cameraPose = CameraPose(eye = Vec3(0f, 0f, 5f), center = Vec3(12f, 0f, 5f), up = Vec3(0f, 0f, 1f))
        val wornExtents = Vec3(0.3f, 0.3f, 0.75f)
        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
            showHoverTextLabels = true
            showAvatarNameplateLabels = false
        }

        coordinator.update(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 2_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarPoseProvider = { ownerPose },
            isRiggedProvider = { it.localId == wornAnimeshChild.localId || it.localId == rezzedAnimeshChild.localId },
            riggedHalfExtentsProvider = {
                when (it.localId) {
                    wornAnimeshChild.localId -> wornExtents
                    else -> null
                }
            },
        )

        val (bonePos, boneRot) = ownerPose.attachmentTransform(wornAnimeshRoot.attachmentPoint)
        val expectedWornWorldPos = avPos + (bonePos + boneRot.rotate(wornAnimeshRoot.position))
        val expectedWornPoint = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(expectedWornWorldPos.x, expectedWornWorldPos.y, expectedWornWorldPos.z + wornExtents.z + 0.25f),
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        val wornLabel = coordinator.projectedWorldLabels.value.first { it.localId == wornAnimeshChild.localId }
        assertEquals(expectedWornPoint.x, wornLabel.screenX, 0.5f)
        assertEquals(expectedWornPoint.y, wornLabel.screenY, 0.5f)

        // Rezzed rigged Animesh child with null posed extents anchors to animeshRoot worldPos + obj.scale.z * 0.5f.
        val expectedRezzedPoint = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(
                rezzedAnimeshRootPos.x,
                rezzedAnimeshRootPos.y,
                rezzedAnimeshRootPos.z + (rezzedAnimeshChild.scale.z * 0.5f) + 0.25f,
            ),
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        val rezzedLabel = coordinator.projectedWorldLabels.value.first { it.localId == rezzedAnimeshChild.localId }
        assertEquals(expectedRezzedPoint.x, rezzedLabel.screenX, 0.5f)
        assertEquals(expectedRezzedPoint.y, rezzedLabel.screenY, 0.5f)
    }

    @Test
    fun `projectLabels and projectScriptErrorBadges enforce maxAvatarDistanceMeters for remote avatars and worn attachments while keeping self and world objects`() {
        val store = SceneStore()
        val selfId = UUID(20L, 1L)
        val nearId = UUID(20L, 2L)
        val farId = UUID(20L, 3L)
        val selfAttId = UUID(20L, 11L)
        val nearAttId = UUID(20L, 12L)
        val farAttRootId = UUID(20L, 13L)
        val farAttChildId = UUID(20L, 14L)
        val worldPrimId = UUID(20L, 15L)

        // Camera at (0, 0, 2.5) looking along +X. Cap will be 8m.
        val selfAv = SimObject(
            localId = 1L,
            fullId = selfId,
            pcode = PCode.AVATAR,
            position = Vec3(15f, -1f, 2f), // 15m away, exempt because self
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val nearAv = SimObject(
            localId = 2L,
            fullId = nearId,
            pcode = PCode.AVATAR,
            position = Vec3(5f, 0f, 2f), // 5m away, within 8m cap
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val farAv = SimObject(
            localId = 3L,
            fullId = farId,
            pcode = PCode.AVATAR,
            position = Vec3(14f, 1f, 2f), // 14m away, beyond 8m cap
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val selfAtt = SimObject(
            localId = 11L,
            fullId = selfAttId,
            parentId = selfAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.1f),
            text = "Self Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val nearAtt = SimObject(
            localId = 12L,
            fullId = nearAttId,
            parentId = nearAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.1f),
            text = "Near Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val farAttRoot = SimObject(
            localId = 13L,
            fullId = farAttRootId,
            parentId = farAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.1f),
            text = "Far Root Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val farAttChild = SimObject(
            localId = 14L,
            fullId = farAttChildId,
            parentId = farAttRoot.localId,
            attachmentPoint = 0,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.2f),
            text = "Far Child Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val worldPrim = SimObject(
            localId = 15L,
            fullId = worldPrimId,
            pcode = PCode.PRIM,
            position = Vec3(16f, 0f, 2f), // 16m away, non-attachment world object
            text = "World Sign",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )

        store.putForTest(selfAv)
        store.putForTest(nearAv)
        store.putForTest(farAv)
        store.putForTest(selfAtt)
        store.putForTest(nearAtt)
        store.putForTest(farAttRoot)
        store.putForTest(farAttChild)
        store.putForTest(worldPrim)

        val nowMs = 1_700_000_050_000L
        val utterances = mapOf(
            nearId to listOf(OverheadChatUtterance(1L, nearId, "Near Av", null, false, "Hi nearby", ChatType.NORMAL, nowMs - 500L)),
            farId to listOf(OverheadChatUtterance(2L, farId, "Far Av", null, false, "Secret far chat", ChatType.NORMAL, nowMs - 500L)),
            selfAttId to listOf(OverheadChatUtterance(3L, selfAttId, "Self Att", null, true, "Self att chat", ChatType.NORMAL, nowMs - 500L)),
            nearAttId to listOf(OverheadChatUtterance(4L, nearAttId, "Near Att", null, true, "Near att chat", ChatType.NORMAL, nowMs - 500L)),
            farAttRootId to listOf(OverheadChatUtterance(5L, farAttRootId, "Far Att", null, true, "Far att chat", ChatType.NORMAL, nowMs - 500L)),
            worldPrimId to listOf(OverheadChatUtterance(6L, worldPrimId, "World Sign", null, true, "World chat", ChatType.NORMAL, nowMs - 500L)),
        )
        val voiceInputs = mapOf(
            nearId to ProjectedVoiceCaptionInput(nearId, "Near voice", nowMs - 200L, isFinal = false, intensity = 0.9f),
            farId to ProjectedVoiceCaptionInput(farId, "Far voice", nowMs - 200L, isFinal = false, intensity = 0.9f),
        )
        val pin = SpatialPin(
            id = UUID(20L, 99L),
            gridScope = "agni",
            regionName = "Ahern",
            x = 18f,
            y = 0f,
            z = 2.5f,
            title = "Far Pin",
            category = SpatialPinCategory.PHOTO_SPOT,
            color = SpatialPinColor.CYAN,
        )

        fun errorGroup(objectId: UUID, name: String): ScriptDebugObjectGroup = ScriptDebugObjectGroup(
            objectId = objectId,
            objectName = name,
            ownerId = selfId,
            position = Vec3(14f, 0f, 2f),
            entries = listOf(
                ScriptDebugEntry(
                    id = 1L,
                    objectId = objectId,
                    objectName = name,
                    ownerId = selfId,
                    position = Vec3(14f, 0f, 2f),
                    message = "Script error",
                    timestampMs = nowMs,
                ),
            ),
            unreadCount = 1,
            lastTimestampMs = nowMs,
        )

        val scriptErrorGroups = listOf(
            errorGroup(selfAttId, "Self Att"),
            errorGroup(nearAttId, "Near Att"),
            errorGroup(farAttRootId, "Far Att Root"),
            errorGroup(farAttChildId, "Far Att Child"),
            errorGroup(worldPrimId, "World Sign"),
        )

        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        fun complexityReport(avatarId: UUID, localId: Long) = AvatarComplexityReport(
            avatarId = avatarId,
            localId = localId,
            score = 85_000,
            attachmentCount = 4,
            triangleEstimate = 12_000,
            isJellyDoll = false,
        )

        fun projectWithCap(cap: Float?): List<ProjectedWorldLabel> = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = { id ->
                when (id) {
                    selfId -> "Self Resident"
                    nearId -> "Near Resident"
                    farId -> "Far Resident"
                    else -> null
                }
            },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = selfAv.localId,
            width = 1080,
            height = 2400,
            showHoverText = true,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            nowNanos = 1_000_000_000L,
            maxDistanceMeters = 40f,
            avatarPoseProvider = { AvatarRig.computePose(1.8f) },
            showChatBubbles = true,
            allowChatBubbles = true,
            showObjectChatBubbles = true,
            nowMs = nowMs,
            overheadChatUtterances = utterances,
            showComplexityXRay = true,
            avatarComplexityProvider = {
                when (it) {
                    nearAv.localId -> complexityReport(nearId, nearAv.localId)
                    farAv.localId -> complexityReport(farId, farAv.localId)
                    else -> null
                }
            },
            showVoiceCaptionBubbles = true,
            allowVoiceCaptionBubbles = true,
            voiceCaptionInputs = voiceInputs,
            showSpatialPins = true,
            spatialPins = listOf(pin),
            avatarNameplateConfig = AvatarNameplateRenderConfig(showOwnNameplate = true),
            maxAvatarDistanceMeters = cap,
        )

        val cappedLabels = projectWithCap(8f)
        val cappedNameplates = cappedLabels.filter { it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE }
        val cappedBubbles = cappedLabels.filter { it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE }
        val cappedVoices = cappedLabels.filter { it.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE }
        val cappedHovers = cappedLabels.filter { it.kind == ProjectedWorldLabelKind.HOVER_TEXT }
        val cappedPins = cappedLabels.filter { it.kind == ProjectedWorldLabelKind.SPATIAL_PIN }

        assertEquals(setOf(selfAv.localId, nearAv.localId), cappedNameplates.map { it.localId }.toSet())
        assertTrue(
            "Near avatar complexity X-Ray badge should remain visible",
            cappedNameplates.first { it.localId == nearAv.localId }.arcScore == 85_000,
        )
        assertTrue(
            "Far remote avatar nameplate and distance tag must be omitted",
            cappedNameplates.none { it.localId == farAv.localId },
        )
        assertEquals(setOf(nearAv.localId, selfAtt.localId, nearAtt.localId, worldPrim.localId), cappedBubbles.map { it.localId }.toSet())
        assertEquals(setOf(nearAv.localId), cappedVoices.map { it.localId }.toSet())
        assertEquals(setOf(selfAtt.localId, nearAtt.localId, worldPrim.localId), cappedHovers.map { it.localId }.toSet())
        assertEquals(setOf(pin.id), cappedPins.map { it.pinId }.toSet())

        val cappedBadges = WorldLabelProjector.projectScriptErrorBadges(
            scene = store,
            groups = scriptErrorGroups,
            selfAvatarId = selfId,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = selfAv.localId,
            width = 1080,
            height = 2400,
            nowNanos = 1_000_000_000L,
            maxDistanceMeters = 40f,
            avatarPoseProvider = { AvatarRig.computePose(1.8f) },
            maxAvatarDistanceMeters = 8f,
        )
        assertEquals(
            setOf(selfAttId, nearAttId, worldPrimId),
            cappedBadges.map { it.objectId }.toSet(),
        )

        // Non-finite or negative caps behave as uncapped (matching SharedSceneCuller).
        for (uncapped in listOf(null, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val labels = projectWithCap(uncapped)
            assertTrue(
                "Far avatar should be visible when cap=$uncapped",
                labels.any { it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE && it.localId == farAv.localId },
            )
            assertTrue(
                "Far attachment hover should be visible when cap=$uncapped",
                labels.any { it.kind == ProjectedWorldLabelKind.HOVER_TEXT && it.localId == farAttRoot.localId },
            )
        }

        // Zero cap hides all remote avatars and remote attachments while keeping self and world prims.
        val zeroCapLabels = projectWithCap(0f)
        assertEquals(
            setOf(selfAv.localId),
            zeroCapLabels.filter { it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE }.map { it.localId }.toSet(),
        )
        assertEquals(
            setOf(selfAtt.localId, worldPrim.localId),
            zeroCapLabels.filter { it.kind == ProjectedWorldLabelKind.HOVER_TEXT }.map { it.localId }.toSet(),
        )
    }

    @Test
    fun `SharedProjectedWorldLabelCoordinator immediately prunes out-of-range avatar labels when maxAvatarDistanceMeters tightens within throttle interval`() {
        val store = SceneStore()
        val selfId = UUID(21L, 1L)
        val nearId = UUID(21L, 2L)
        val farId = UUID(21L, 3L)
        val farAttId = UUID(21L, 13L)

        val selfAv = SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(0f, 0f, 2f))
        val nearAv = SimObject(localId = 2L, fullId = nearId, pcode = PCode.AVATAR, position = Vec3(5f, 0f, 2f))
        val farAv = SimObject(localId = 3L, fullId = farId, pcode = PCode.AVATAR, position = Vec3(14f, 0f, 2f))
        val farAtt = SimObject(
            localId = 13L,
            fullId = farAttId,
            parentId = farAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.1f),
            text = "Far Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        store.putForTest(selfAv)
        store.putForTest(nearAv)
        store.putForTest(farAv)
        store.putForTest(farAtt)

        val nowMs = 1_700_000_060_000L
        val farBadgeGroup = ScriptDebugObjectGroup(
            objectId = farAttId,
            objectName = "Far Titler",
            ownerId = farId,
            position = Vec3(14f, 0f, 2f),
            entries = listOf(
                ScriptDebugEntry(1L, farAttId, "Far Titler", farId, Vec3(14f, 0f, 2f), "Error", nowMs),
            ),
            unreadCount = 1,
            lastTimestampMs = nowMs,
        )

        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
            showWorldHoverTextLabels = true
            showAvatarNameplateLabels = true
            allowAvatarNameplateLabels = true
        }
        val throttleNanos = 1_000_000_000L // 1 second

        fun step(nowNanos: Long, maxAvDist: Float?) {
            coordinator.update(
                scene = store,
                selfAvatarId = selfId,
                knownNameProvider = { id -> if (id == nearId) "Near" else "Far" },
                pose = pose,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 128f,
                selfLocalId = selfAv.localId,
                viewportWidth = 1080,
                viewportHeight = 2400,
                nowNanos = nowNanos,
                destroyed = false,
                cubemapPoseOverride = null,
                stereoPreviewEnabled = false,
                lastStereoEyes = null,
                avatarPoseProvider = { AvatarRig.computePose(1.8f) },
                scriptDebugGroups = listOf(farBadgeGroup),
                minUpdateIntervalNanos = throttleNanos,
                nowMs = nowMs,
                maxAvatarDistanceMeters = maxAvDist,
            )
        }

        // Frame 1: uncapped -> near + far avatars and far attachment label + script error badge are visible.
        step(nowNanos = 10_000_000_000L, maxAvDist = null)
        assertEquals(
            setOf(nearAv.localId, farAv.localId, farAtt.localId),
            coordinator.projectedWorldLabels.value.map { it.localId }.toSet(),
        )
        assertEquals(setOf(farAttId), coordinator.projectedScriptErrorBadges.value.map { it.objectId }.toSet())

        // Frame 2 (1ms later, well inside throttle interval): tightening @camavdist to 8m prunes immediately.
        step(nowNanos = 10_001_000_000L, maxAvDist = 8f)
        assertEquals(
            setOf(nearAv.localId),
            coordinator.projectedWorldLabels.value.map { it.localId }.toSet(),
        )
        assertTrue(
            "Far attachment script error badge must be pruned immediately",
            coordinator.projectedScriptErrorBadges.value.isEmpty(),
        )

        // Frame 3 (2ms later, still inside throttle interval): clearing @camavdist restores immediately.
        step(nowNanos = 10_002_000_000L, maxAvDist = null)
        assertEquals(
            setOf(nearAv.localId, farAv.localId, farAtt.localId),
            coordinator.projectedWorldLabels.value.map { it.localId }.toSet(),
        )
        assertEquals(setOf(farAttId), coordinator.projectedScriptErrorBadges.value.map { it.objectId }.toSet())
    }

    @Test
    fun `Filament and GLES scene sync forward rlvaMaxAvatarDistanceMeters into projectedLabels update`() {
        val filamentSource = KotlinPackageSourceLookup.readPackageSources("world" to "app.linkpoint.viewer.world")
        val glesSource = KotlinPackageSourceLookup.readPackageSources("world" to "app.linkpoint.viewer.world.gles")

        val filamentCall = filamentSource.substringAfter("projectedLabels.update(").substringBefore("gizmoController.updateFrame(")
        val glesCall = glesSource.substringAfter("projectedLabels.update(").substringBefore("gizmoController.updateFrame(")

        assertTrue(
            "Filament WorldRendererSceneSyncFrameUpdate must pass rlvaMaxAvatarDistanceMeters to projectedLabels.update",
            "maxAvatarDistanceMeters = rlvaMaxAvatarDistanceMeters" in filamentCall,
        )
        assertTrue(
            "GLES GlesWorldRendererSceneSync must pass rlvaMaxAvatarDistanceMeters to projectedLabels.update",
            "maxAvatarDistanceMeters = rlvaMaxAvatarDistanceMeters" in glesCall,
        )
    }

    @Test
    fun `projectLabels maps speaking, muted, idle, and non-voice participants onto avatar nameplates`() {
        val store = SceneStore()
        val selfId = UUID(10L, 1L)
        val loudSpeakerId = UUID(10L, 2L)
        val normalSpeakerId = UUID(10L, 3L)
        val mutedPeerId = UUID(10L, 4L)
        val idlePeerId = UUID(10L, 5L)
        val nonVoicePeerId = UUID(10L, 6L)

        store.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(0f, 0f, 2f)))
        store.putForTest(SimObject(localId = 2L, fullId = loudSpeakerId, pcode = PCode.AVATAR, position = Vec3(6f, -1f, 2f)))
        store.putForTest(SimObject(localId = 3L, fullId = normalSpeakerId, pcode = PCode.AVATAR, position = Vec3(8f, 0f, 2f)))
        store.putForTest(SimObject(localId = 4L, fullId = mutedPeerId, pcode = PCode.AVATAR, position = Vec3(10f, 1f, 2f)))
        store.putForTest(SimObject(localId = 5L, fullId = idlePeerId, pcode = PCode.AVATAR, position = Vec3(12f, -0.5f, 2f)))
        store.putForTest(SimObject(localId = 6L, fullId = nonVoicePeerId, pcode = PCode.AVATAR, position = Vec3(14f, 0.5f, 2f)))

        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val names = mapOf(
            loudSpeakerId to "Maya Lin",
            normalSpeakerId to "Devon Park",
            mutedPeerId to "Sora Vance",
            idlePeerId to "Alex Chen",
            nonVoicePeerId to "Jordan Cole",
        )
        val participants = mapOf(
            loudSpeakerId to VoiceParticipant(agentId = loudSpeakerId, level = 0.78f, speaking = true, muted = false),
            normalSpeakerId to VoiceParticipant(agentId = normalSpeakerId, level = 0.48f, speaking = true, muted = false),
            // Even if a stale frame reports speaking=true alongside muted=true, muted must suppress speaking.
            mutedPeerId to VoiceParticipant(agentId = mutedPeerId, level = 0.60f, speaking = true, muted = true),
            idlePeerId to VoiceParticipant(agentId = idlePeerId, level = 0.05f, speaking = false, muted = false),
        )

        val labels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            voiceParticipants = participants,
        ).associateBy { it.avatarFullId }

        val loud = labels.getValue(loudSpeakerId)
        assertTrue(loud.voiceEnabled)
        assertTrue(loud.voiceSpeaking)
        assertFalse(loud.voiceMuted)
        assertEquals(3, WorldLabelProjector.voiceLevelBand(loud.voiceLevel, loud.voiceSpeaking, loud.voiceMuted))

        val normal = labels.getValue(normalSpeakerId)
        assertTrue(normal.voiceEnabled)
        assertTrue(normal.voiceSpeaking)
        assertFalse(normal.voiceMuted)
        assertEquals(2, WorldLabelProjector.voiceLevelBand(normal.voiceLevel, normal.voiceSpeaking, normal.voiceMuted))

        val muted = labels.getValue(mutedPeerId)
        assertTrue(muted.voiceEnabled)
        assertFalse(muted.voiceSpeaking)
        assertTrue(muted.voiceMuted)
        assertEquals(0, WorldLabelProjector.voiceLevelBand(muted.voiceLevel, muted.voiceSpeaking, muted.voiceMuted))
        assertEquals(0f, muted.voiceLevel, 0.0001f)

        val idle = labels.getValue(idlePeerId)
        assertTrue(idle.voiceEnabled)
        assertFalse(idle.voiceSpeaking)
        assertFalse(idle.voiceMuted)
        assertEquals(0f, idle.voiceLevel, 0.0001f)

        val nonVoice = labels.getValue(nonVoicePeerId)
        assertFalse(nonVoice.voiceEnabled)
        assertFalse(nonVoice.voiceSpeaking)
        assertFalse(nonVoice.voiceMuted)
        assertEquals(0f, nonVoice.voiceLevel, 0.0001f)
    }

    @Test
    fun `labelsChanged quantizes voice amplitude bands to suppress idle jitter while detecting band transitions`() {
        val base = ProjectedWorldLabel(
            localId = 42L,
            kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
            text = "Devon Park",
            secondaryText = "6.8m",
            screenX = 540f,
            screenY = 900f,
            distanceMeters = 6.8f,
            avatarFullId = UUID(11L, 1L),
            voiceEnabled = true,
            voiceSpeaking = true,
            voiceLevel = 0.42f,
            voiceMuted = false,
        )

        // Jitter within band 2 (0.35f..<0.65f) must NOT trigger a redraw.
        val jitterSameBand = base.copy(voiceLevel = 0.58f)
        assertFalse(
            "Small voice level jitter inside the same band should not trigger labelsChanged",
            WorldLabelProjector.labelsChanged(listOf(base), listOf(jitterSameBand)),
        )

        // Crossing into band 3 (>= 0.65f) MUST trigger a redraw.
        val loudBand = base.copy(voiceLevel = 0.72f)
        assertTrue(
            "Crossing into loud voice band must trigger labelsChanged",
            WorldLabelProjector.labelsChanged(listOf(base), listOf(loudBand)),
        )

        // Crossing into peak band 4 (>= 0.88f) MUST trigger a redraw.
        val peakBand = base.copy(voiceLevel = 0.94f)
        assertTrue(
            "Crossing into peak voice band must trigger labelsChanged",
            WorldLabelProjector.labelsChanged(listOf(loudBand), listOf(peakBand)),
        )

        // Toggling muted or speaking state MUST trigger a redraw.
        val muted = base.copy(voiceSpeaking = false, voiceMuted = true, voiceLevel = 0f)
        assertTrue(
            "Muting a speaking participant must trigger labelsChanged",
            WorldLabelProjector.labelsChanged(listOf(base), listOf(muted)),
        )

        // Disconnecting voice (voiceEnabled=false) MUST trigger a redraw.
        val disconnected = muted.copy(voiceEnabled = false, voiceMuted = false)
        assertTrue(
            "Leaving voice must trigger labelsChanged",
            WorldLabelProjector.labelsChanged(listOf(muted), listOf(disconnected)),
        )
    }

    @Test
    fun `SharedProjectedWorldLabelCoordinator clears voice state on disconnect and when avatar names are disallowed`() {
        val store = SceneStore()
        val selfId = UUID(12L, 1L)
        val peerId = UUID(12L, 2L)
        store.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(0f, 0f, 2f)))
        store.putForTest(SimObject(localId = 2L, fullId = peerId, pcode = PCode.AVATAR, position = Vec3(8f, 0f, 2f)))

        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
            showAvatarNameplateLabels = true
            allowAvatarNameplateLabels = true
            showComplexityXRay = true
        }
        val speakingMap = mapOf(
            peerId to VoiceParticipant(agentId = peerId, level = 0.76f, speaking = true, muted = false),
        )
        val arcReport = AvatarComplexityReport(
            avatarId = peerId,
            localId = 2L,
            score = 45_000,
            attachmentCount = 4,
            triangleEstimate = 20_000,
            isJellyDoll = false,
        )

        // Frame 1: voice connected with speaking peer
        coordinator.update(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = { id -> if (id == peerId) "Maya Lin" else null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            viewportWidth = 1080,
            viewportHeight = 2400,
            nowNanos = 1_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarComplexityProvider = { id -> if (id == 2L) arcReport else null },
            voiceParticipants = speakingMap,
        )
        val connectedLabel = coordinator.projectedWorldLabels.value.single()
        assertTrue(connectedLabel.voiceEnabled)
        assertTrue(connectedLabel.voiceSpeaking)
        assertEquals(0.75f, connectedLabel.voiceLevel, 0.0001f)

        // Disabling allowAvatarNameplateLabels (RLVa @shownames=n / Privacy Shield) immediately strips voice state too.
        coordinator.allowAvatarNameplateLabels = false
        val strippedLabel = coordinator.projectedWorldLabels.value.single()
        assertFalse(strippedLabel.voiceEnabled)
        assertFalse(strippedLabel.voiceSpeaking)
        assertFalse(strippedLabel.voiceMuted)
        assertEquals(0f, strippedLabel.voiceLevel, 0.0001f)

        // Re-enable names and simulate voice disconnect (emptyMap passed when state != CONNECTED)
        coordinator.allowAvatarNameplateLabels = true
        coordinator.update(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = { id -> if (id == peerId) "Maya Lin" else null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            viewportWidth = 1080,
            viewportHeight = 2400,
            nowNanos = 2_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarComplexityProvider = { id -> if (id == 2L) arcReport else null },
            voiceParticipants = emptyMap(),
        )
        val disconnectedLabel = coordinator.projectedWorldLabels.value.single()
        assertFalse(disconnectedLabel.voiceEnabled)
        assertFalse(disconnectedLabel.voiceSpeaking)
        assertFalse(disconnectedLabel.voiceMuted)
        assertEquals(0f, disconnectedLabel.voiceLevel, 0.0001f)
    }
}
