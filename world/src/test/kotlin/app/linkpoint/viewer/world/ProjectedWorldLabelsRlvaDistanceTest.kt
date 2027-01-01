package app.linkpoint.viewer.world

import app.linkpoint.core.model.OverheadChatUtterance
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.AvatarNameplateRenderConfig
import app.linkpoint.viewer.world.shared.ProjectedVoiceCaptionInput
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ProjectedWorldLabelsRlvaDistanceTest {
    @Test
    fun projectLabelsAndScriptErrorBadgesEnforceMaxAvatarDistanceMetersWhileKeepingSelfAndWorldObjects() {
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
            position = Vec3(15f, -1f, 2f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val nearAv = SimObject(
            localId = 2L,
            fullId = nearId,
            pcode = PCode.AVATAR,
            position = Vec3(5f, 0f, 2f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val farAv = SimObject(
            localId = 3L,
            fullId = farId,
            pcode = PCode.AVATAR,
            position = Vec3(14f, 1f, 2f),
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
            position = Vec3(16f, 0f, 2f),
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
        assertEquals(85_000, cappedNameplates.first { it.localId == nearAv.localId }.arcScore)
        assertTrue(cappedNameplates.none { it.localId == farAv.localId })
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
        assertEquals(setOf(selfAttId, nearAttId, worldPrimId), cappedBadges.map { it.objectId }.toSet())

        for (uncapped in listOf(null, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val labels = projectWithCap(uncapped)
            assertTrue(labels.any { it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE && it.localId == farAv.localId })
            assertTrue(labels.any { it.kind == ProjectedWorldLabelKind.HOVER_TEXT && it.localId == farAttRoot.localId })
        }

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
    fun coordinatorImmediatelyPrunesOutOfRangeLabelsWhenMaxAvatarDistanceTightensWithinThrottleInterval() {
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
        val throttleNanos = 1_000_000_000L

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

        step(nowNanos = 10_000_000_000L, maxAvDist = null)
        assertEquals(
            setOf(nearAv.localId, farAv.localId, farAtt.localId),
            coordinator.projectedWorldLabels.value.map { it.localId }.toSet(),
        )
        assertEquals(setOf(farAttId), coordinator.projectedScriptErrorBadges.value.map { it.objectId }.toSet())

        // Tightening @camavdist 1ms later (well inside 1s throttle) prunes immediately.
        step(nowNanos = 10_001_000_000L, maxAvDist = 8f)
        assertEquals(
            setOf(nearAv.localId),
            coordinator.projectedWorldLabels.value.map { it.localId }.toSet(),
        )
        assertTrue(coordinator.projectedScriptErrorBadges.value.isEmpty())

        // Clearing @camavdist 2ms later (still inside 1s throttle) restores immediately.
        step(nowNanos = 10_002_000_000L, maxAvDist = null)
        assertEquals(
            setOf(nearAv.localId, farAv.localId, farAtt.localId),
            coordinator.projectedWorldLabels.value.map { it.localId }.toSet(),
        )
        assertEquals(setOf(farAttId), coordinator.projectedScriptErrorBadges.value.map { it.objectId }.toSet())
    }

    @Test
    fun `remote avatar nameplates project beyond governor-shrunk world draw distance up to maxAvatarDistanceMeters`() {
        val store = SceneStore()
        val selfId = UUID(22L, 1L)
        val midAvId = UUID(22L, 2L)
        val beyondAvId = UUID(22L, 3L)
        val farWorldPrimId = UUID(22L, 4L)

        // Camera at (0, 0, 2.5) looking along +X; world label cap / shrunk world draw = 64m, avatar draw = 108.8m.
        val selfAv = SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(5f, 0f, 2f), scale = Vec3(0.5f, 0.5f, 1.8f))
        val midAv = SimObject(localId = 2L, fullId = midAvId, pcode = PCode.AVATAR, position = Vec3(85f, 0f, 2f), scale = Vec3(0.5f, 0.5f, 1.8f))
        val beyondAv = SimObject(localId = 3L, fullId = beyondAvId, pcode = PCode.AVATAR, position = Vec3(115f, 0f, 2f), scale = Vec3(0.5f, 0.5f, 1.8f))
        val farWorldPrim = SimObject(
            localId = 4L,
            fullId = farWorldPrimId,
            pcode = PCode.PRIM,
            position = Vec3(85f, 1f, 2f),
            text = "Far World Sign",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        store.putForTest(selfAv)
        store.putForTest(midAv)
        store.putForTest(beyondAv)
        store.putForTest(farWorldPrim)

        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val shrunkWorldDraw = 64f
        val protectAvatarsDraw = 108.8f
        val expandedFarPlane = WorldRenderOptimization.resolveFrustumFarDistanceMeters(
            effectiveWorldDrawDistanceMeters = shrunkWorldDraw,
            effectiveAvatarDrawDistanceMeters = protectAvatarsDraw,
        )

        val labels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = { id ->
                when (id) {
                    midAvId -> "Mid Resident"
                    beyondAvId -> "Beyond Resident"
                    else -> null
                }
            },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = expandedFarPlane,
            selfLocalId = selfAv.localId,
            width = 1080,
            height = 2400,
            nowNanos = 1_000_000_000L,
            showHoverText = true,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            maxDistanceMeters = shrunkWorldDraw,
            maxAvatarDistanceMeters = protectAvatarsDraw,
        )

        val labelIds = labels.map { it.localId }.toSet()
        assertTrue("Remote avatar nameplate at 85m is displayed beyond 64m world draw distance", midAv.localId in labelIds)
        assertTrue("Remote avatar beyond 108.8m is culled", beyondAv.localId !in labelIds)
        assertTrue("World prim hover text at 85m is still culled past 64m world draw distance", farWorldPrim.localId !in labelIds)
    }

    @Test
    fun perAvatarNameVisibilityResolverShowsExemptedPartnerAndPrunesNonExemptedStranger() {
        val store = SceneStore()
        val selfId = UUID(23L, 1L)
        val partnerId = UUID(23L, 2L)
        val strangerId = UUID(23L, 3L)

        val selfAv = SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(5f, 0f, 2f), scale = Vec3(0.5f, 0.5f, 1.8f))
        val partnerAv = SimObject(localId = 2L, fullId = partnerId, pcode = PCode.AVATAR, position = Vec3(8f, -1f, 2f), scale = Vec3(0.5f, 0.5f, 1.8f))
        val strangerAv = SimObject(localId = 3L, fullId = strangerId, pcode = PCode.AVATAR, position = Vec3(8f, 1f, 2f), scale = Vec3(0.5f, 0.5f, 1.8f))
        store.putForTest(selfAv)
        store.putForTest(partnerAv)
        store.putForTest(strangerAv)

        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val nameProvider: (UUID) -> String? = { id ->
            when (id) {
                selfId -> "Self Resident"
                partnerId -> "Alice Partner"
                strangerId -> "Bob Stranger"
                else -> null
            }
        }

        val selectiveConfig = AvatarNameplateRenderConfig(
            showOwnNameplate = true,
            nameVisibilityResolver = { avatarId, isSelf -> isSelf || avatarId == partnerId },
        )
        val projected = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = nameProvider,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = selfAv.localId,
            width = 1080,
            height = 2400,
            nowNanos = 1_000_000_000L,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            avatarNameplateConfig = selectiveConfig,
        )
        assertEquals(
            setOf(selfAv.localId, partnerAv.localId),
            projected.map { it.localId }.toSet(),
        )

        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
            showWorldHoverTextLabels = false
            showAvatarNameplateLabels = true
            allowAvatarNameplateLabels = true
            avatarNameplateConfig = AvatarNameplateRenderConfig(showOwnNameplate = true)
        }
        coordinator.update(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = nameProvider,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = selfAv.localId,
            viewportWidth = 1080,
            viewportHeight = 2400,
            nowNanos = 2_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarPoseProvider = { AvatarRig.computePose(1.8f) },
            scriptDebugGroups = emptyList(),
            minUpdateIntervalNanos = 1_000_000_000L,
            nowMs = 1_700_000_070_000L,
        )
        assertEquals(
            setOf(selfAv.localId, partnerAv.localId, strangerAv.localId),
            coordinator.projectedWorldLabels.value.map { it.localId }.toSet(),
        )

        // Updating avatarNameplateConfig with a selective resolver prunes stranger immediately.
        coordinator.avatarNameplateConfig = selectiveConfig
        assertEquals(
            setOf(selfAv.localId, partnerAv.localId),
            coordinator.projectedWorldLabels.value.map { it.localId }.toSet(),
        )
    }
}
