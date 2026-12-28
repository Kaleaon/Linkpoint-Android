package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarGroupTitleMode
import app.linkpoint.core.scene.AvatarNameplateMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.NameplateAccentKind
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.viewer.world.shared.AvatarNameplateRenderConfig
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import app.linkpoint.viewer.world.shared.computeBriefNameplateAlpha
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class AvatarNameplateModesTest {
    private val selfId = UUID(1L, 1L)
    private val peerContactSetId = UUID(2L, 2L)
    private val peerFriendId = UUID(3L, 3L)
    private val peerBlockedId = UUID(4L, 4L)

    private val cameraPose = CameraPose(
        eye = Vec3(0f, 0f, 2f),
        center = Vec3(10f, 0f, 2f),
        up = Vec3(0f, 0f, 1f),
    )

    private fun buildScene(): SceneStore {
        val store = SceneStore()
        store.putForTest(
            SimObject(
                localId = 100L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(5f, 0f, 1.5f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
                avatarGroupTitle = "Linkpoint Builders",
            ),
        )
        store.putForTest(
            SimObject(
                localId = 101L,
                fullId = peerContactSetId,
                pcode = PCode.AVATAR,
                position = Vec3(10f, -1f, 1.5f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
                avatarGroupTitle = "VIP Circle",
            ),
        )
        store.putForTest(
            SimObject(
                localId = 102L,
                fullId = peerFriendId,
                pcode = PCode.AVATAR,
                position = Vec3(10f, 1f, 1.5f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
                avatarGroupTitle = "Neon Club Host",
            ),
        )
        store.putForTest(
            SimObject(
                localId = 103L,
                fullId = peerBlockedId,
                pcode = PCode.AVATAR,
                position = Vec3(12f, 0f, 1.5f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
                avatarGroupTitle = "Muted Group",
            ),
        )
        return store
    }

    @Test
    fun `brief alpha curve holds steady then fades smoothly to zero`() {
        assertEquals(1f, computeBriefNameplateAlpha(elapsedMs = 0L, durationMs = 10_000L), 1e-4f)
        assertEquals(1f, computeBriefNameplateAlpha(elapsedMs = 8_500L, durationMs = 10_000L), 1e-4f)
        val midFade = computeBriefNameplateAlpha(elapsedMs = 9_250L, durationMs = 10_000L)
        assertEquals(0.5f, midFade, 1e-3f)
        assertEquals(0f, computeBriefNameplateAlpha(elapsedMs = 10_000L, durationMs = 10_000L), 1e-4f)
        assertEquals(0f, computeBriefNameplateAlpha(elapsedMs = 15_000L, durationMs = 10_000L), 1e-4f)
    }

    @Test
    fun `off on and briefly modes filter and fade nameplates`() {
        val scene = buildScene()
        val offLabels = WorldLabelProjector.projectLabels(
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { "Avatar" },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 100L,
            width = 1080,
            height = 1920,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            nowMs = 10_000L,
            avatarNameplateConfig = AvatarNameplateRenderConfig(mode = AvatarNameplateMode.OFF),
        )
        assertTrue(offLabels.isEmpty())

        val briefConfig = AvatarNameplateRenderConfig(
            mode = AvatarNameplateMode.BRIEFLY,
            briefDurationMs = 10_000L,
        )
        val briefMid = WorldLabelProjector.projectLabels(
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { "Avatar" },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 100L,
            width = 1080,
            height = 1920,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            nowMs = 19_250L,
            avatarNameplateConfig = briefConfig,
            briefRevealTimestampsMs = mapOf(
                peerContactSetId to 10_000L, // 9.25s elapsed -> 0.5 alpha
                peerFriendId to 5_000L, // 14.25s elapsed -> expired
            ),
        )
        assertEquals(1, briefMid.size)
        assertEquals(peerContactSetId, briefMid.single().avatarFullId)
        assertEquals(0.5f, briefMid.single().alpha, 1e-3f)
    }

    @Test
    fun `showOwnNameplate and groupTitleMode filter own and peer titles`() {
        val scene = buildScene()
        val ownOnly = WorldLabelProjector.projectLabels(
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { id -> if (id == selfId) "Maya Lin" else "Peer" },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 100L,
            width = 1080,
            height = 1920,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            avatarNameplateConfig = AvatarNameplateRenderConfig(
                mode = AvatarNameplateMode.ON,
                groupTitleMode = AvatarGroupTitleMode.OWN_ONLY,
                showOwnNameplate = true,
            ),
        )
        val selfLabel = ownOnly.first { it.avatarFullId == selfId }
        val peerLabel = ownOnly.first { it.avatarFullId == peerContactSetId }
        assertEquals("Maya Lin", selfLabel.text)
        assertEquals("Linkpoint Builders", selfLabel.groupTitle)
        assertEquals(NameplateAccentKind.SELF, selfLabel.nameplateAccentKind)
        assertNull(peerLabel.groupTitle)

        val allTitles = WorldLabelProjector.projectLabels(
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { "Peer" },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 100L,
            width = 1080,
            height = 1920,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            avatarNameplateConfig = AvatarNameplateRenderConfig(
                mode = AvatarNameplateMode.ON,
                groupTitleMode = AvatarGroupTitleMode.ALL,
                showOwnNameplate = false,
            ),
        )
        assertTrue(allTitles.none { it.avatarFullId == selfId })
        assertEquals("VIP Circle", allTitles.first { it.avatarFullId == peerContactSetId }.groupTitle)
        assertEquals("Neon Club Host", allTitles.first { it.avatarFullId == peerFriendId }.groupTitle)
    }

    @Test
    fun `contact set color takes precedence over friend while blocked stays uncolored`() {
        val emerald = 0xFF45DFA4L
        val contactSets = ContactSetState(
            sets = listOf(
                ContactSet(
                    id = "vip",
                    name = "VIP",
                    colorArgb = emerald,
                    memberIds = listOf(
                        peerContactSetId.toString().lowercase(),
                        peerBlockedId.toString().lowercase(),
                    ),
                ),
            ),
        )
        val friends = setOf(peerContactSetId, peerFriendId, peerBlockedId)
        val blocked = setOf(peerBlockedId)
        val config = AvatarNameplateRenderConfig(
            mode = AvatarNameplateMode.ON,
            showOwnNameplate = true,
            highlightFriends = true,
            colorizeContactSets = true,
            accentResolver = { id, isSelf ->
                AvatarNameplateRenderConfig.resolveResidentAccent(
                    avatarId = id,
                    isSelf = isSelf,
                    contactSetState = contactSets,
                    friendIds = friends,
                    blockedIds = blocked,
                    highlightFriends = true,
                    colorizeContactSets = true,
                )
            },
        )
        val labels = WorldLabelProjector.projectLabels(
            scene = buildScene(),
            selfAvatarId = selfId,
            knownNameProvider = { "Resident" },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 100L,
            width = 1080,
            height = 1920,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            avatarNameplateConfig = config,
        )
        val contactSetLabel = labels.first { it.avatarFullId == peerContactSetId }
        val friendLabel = labels.first { it.avatarFullId == peerFriendId }
        val blockedLabel = labels.first { it.avatarFullId == peerBlockedId }
        val selfLabel = labels.first { it.avatarFullId == selfId }

        assertEquals(NameplateAccentKind.CONTACT_SET, contactSetLabel.nameplateAccentKind)
        assertEquals(emerald.toInt(), contactSetLabel.nameplateAccentColorArgb)
        assertEquals(NameplateAccentKind.FRIEND, friendLabel.nameplateAccentKind)
        assertEquals(NameplateAccentKind.NONE, blockedLabel.nameplateAccentKind)
        assertNull(blockedLabel.nameplateAccentColorArgb)
        assertEquals(NameplateAccentKind.SELF, selfLabel.nameplateAccentKind)
    }

    @Test
    fun `coordinator reveals arriving avatars and re-reveals on tap in brief mode`() {
        val scene = buildScene()
        val coordinator = SharedProjectedWorldLabelCoordinator()
        coordinator.showHoverTextLabels = false
        coordinator.showAvatarNameplateLabels = true
        coordinator.avatarNameplateConfig = AvatarNameplateRenderConfig(
            mode = AvatarNameplateMode.BRIEFLY,
            briefDurationMs = 5_000L,
        )

        coordinator.update(
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { "Resident" },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 100L,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 1_000_000_000L,
            nowMs = 1_000L,
        )
        assertTrue(coordinator.projectedWorldLabels.value.any { it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE && it.avatarFullId == peerContactSetId })

        // After 6 seconds, all initial arrival reveals have faded out.
        coordinator.update(
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { "Resident" },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 100L,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 2_000_000_000L,
            nowMs = 7_000L,
        )
        assertTrue(coordinator.projectedWorldLabels.value.isEmpty())

        // Tapping peerContactSetId reveals that avatar again.
        coordinator.revealAvatarNameplate(peerContactSetId, nowMs = 7_500L)
        coordinator.update(
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { "Resident" },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 100L,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 3_000_000_000L,
            nowMs = 8_000L,
        )
        assertEquals(listOf(peerContactSetId), coordinator.projectedWorldLabels.value.map { it.avatarFullId })
    }
}
