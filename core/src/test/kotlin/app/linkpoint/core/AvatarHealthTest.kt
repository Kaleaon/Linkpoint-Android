package app.linkpoint.core

import app.linkpoint.core.model.CharacterTestGender
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AnimationPlayer
import app.linkpoint.core.scene.AvatarPoseWorkspace
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class AvatarHealthTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun revokePermissionsPacketRoundTripMatchesMessageTemplate() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val objectId = UUID.randomUUID()
        val perms = ScriptPermissionPrompt.PERM_TRIGGER_ANIMATION or ScriptPermissionPrompt.PERM_TAKE_CONTROLS

        val wire193 = 0xFFFF00C1L.toInt()
        assertEquals(wire193, Msg.RevokePermissions)

        val out = Messages.revokePermissions(agentId, sessionId, objectId, perms)
        assertEquals(Msg.RevokePermissions, out.id)
        assertTrue(out.reliable)

        val encoded = PacketCodec.encode(7, 0, out.id, out.body)
        assertArrayEquals(
            byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x00, 0xC1.toByte()),
            encoded.copyOfRange(6, 10),
        )
        val decoded = PacketCodec.decode(encoded)
        assertEquals(Msg.RevokePermissions, decoded.messageId)

        val r = WireReader(decoded.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(objectId, r.uuid())
        assertEquals(perms.toLong() and 0xFFFFFFFFL, r.u32())
        assertEquals(0, r.remaining)

        // Default bitmask uses ALL_REVOCABLE_PERMISSIONS
        val defaultOut = Messages.revokePermissions(agentId, sessionId, objectId)
        val rDefault = WireReader(defaultOut.body)
        rDefault.uuid()
        rDefault.uuid()
        rDefault.uuid()
        assertEquals(ScriptPermissionPrompt.ALL_REVOCABLE_PERMISSIONS.toLong() and 0xFFFFFFFFL, rDefault.u32())
    }

    @Test
    fun avatarAnimationDecodesAnimationSourceListAndHandlesEmptyOrTruncatedSources() {
        val avatarId = UUID.randomUUID()
        val anim1 = UUID.randomUUID()
        val anim2 = UUID.randomUUID()
        val source1 = UUID.randomUUID()
        val source2 = UUID.randomUUID()

        // Full packet with two animations and two animating source objects
        val wFull = WireWriter()
            .uuid(avatarId)
            .u8(2)
            .uuid(anim1).s32(1)
            .uuid(anim2).s32(2)
            .u8(2)
            .uuid(source1)
            .uuid(source2)
            .u8(0) // PhysicalAvatarEventList
        val parsedFull = Messages.parse(Msg.AvatarAnimation, wFull.toByteArray()) as Incoming.AvatarAnimation
        assertEquals(avatarId, parsedFull.avatarId)
        assertEquals(listOf(anim1, anim2), parsedFull.animations)
        assertEquals(listOf(source1, source2), parsedFull.animationSources)

        // Packet with empty AnimationSourceList
        val wEmpty = WireWriter()
            .uuid(avatarId)
            .u8(1)
            .uuid(anim1).s32(1)
            .u8(0)
            .u8(0)
        val parsedEmpty = Messages.parse(Msg.AvatarAnimation, wEmpty.toByteArray()) as Incoming.AvatarAnimation
        assertEquals(listOf(anim1), parsedEmpty.animations)
        assertTrue(parsedEmpty.animationSources.isEmpty())

        // Packet omitting AnimationSourceList completely (legacy/short payload)
        val wShort = WireWriter()
            .uuid(avatarId)
            .u8(1)
            .uuid(anim1).s32(1)
        val parsedShort = Messages.parse(Msg.AvatarAnimation, wShort.toByteArray()) as Incoming.AvatarAnimation
        assertEquals(listOf(anim1), parsedShort.animations)
        assertTrue(parsedShort.animationSources.isEmpty())
    }

    @Test
    fun sceneStoreStoresDeduplicatedNonNullAnimationSourcesAndBumpsRevision() {
        val store = SceneStore()
        val avatarId = UUID.randomUUID()
        val animId = UUID.randomUUID()
        val objA = UUID.randomUUID()
        val objB = UUID.randomUUID()

        val rev0 = store.appearanceRevision.value
        store.applyAvatarAnimation(
            avatarId = avatarId,
            animations = listOf(animId),
            animationSources = listOf(objA, Messages.NULL_UUID, objA, objB),
        )
        val state = store.avatarAppearance(avatarId)!!
        assertEquals(listOf(animId), state.animations)
        assertEquals(listOf(objA, objB), state.animationSources)
        assertTrue(store.appearanceRevision.value > rev0)

        // Updating only sources still bumps appearanceRevision
        val rev1 = store.appearanceRevision.value
        store.applyAvatarAnimation(
            avatarId = avatarId,
            animations = listOf(animId),
            animationSources = listOf(objB),
        )
        assertEquals(listOf(objB), store.avatarAppearance(avatarId)!!.animationSources)
        assertTrue(store.appearanceRevision.value > rev1)
    }

    @Test
    fun refreshAttachmentsRequestsSelfLinksetChildrenWithoutOtherAvatarsOrWorldObjects() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        fun put(localId: Long, parentId: Long, pcode: Int = 9, fullId: UUID = UUID.randomUUID()) {
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = fullId,
                    parentId = parentId,
                    pcode = pcode,
                    position = Vec3.ZERO,
                    rotation = Quat.IDENTITY,
                ),
            )
        }
        put(100L, 0L, PCode.AVATAR, selfId)
        put(200L, 100L)
        put(201L, 200L)
        put(202L, 201L)
        put(203L, 100L)
        put(300L, 0L, PCode.AVATAR)
        put(301L, 300L)
        put(302L, 301L)
        put(400L, 0L)
        put(401L, 400L)
        // A seated foreign avatar and its attachments are not members of our linkset.
        put(500L, 200L, PCode.AVATAR)
        put(501L, 500L)
        val packets = mutableListOf<Outgoing>()
        var syncs = 0
        val coordinator = AvatarHealthCoordinator(
            scene = scene,
            isConnected = { true },
            agentIdProvider = { selfId },
            sessionIdProvider = { sessionId },
            scriptControlsProvider = { ScriptControlState() },
            sendPacket = { packets += it },
            sendAnimations = {},
            releaseScriptControls = {},
            rebakeAvatarTextures = {},
            syncWornAttachments = { syncs++ },
            logSystem = {},
        )
        val result = coordinator.refreshAttachments()
        assertTrue(result.success)
        assertEquals(4, result.refreshedAttachments)
        assertEquals(1, syncs)
        val packet = packets.single()
        assertEquals(Msg.RequestMultipleObjects, packet.id)
        assertTrue(packet.reliable)
        val reader = WireReader(packet.body)
        assertEquals(selfId, reader.uuid())
        assertEquals(sessionId, reader.uuid())
        val ids = List(reader.u8()) {
            assertEquals(0, reader.u8())
            reader.u32()
        }
        assertEquals(setOf(200L, 201L, 202L, 203L), ids.toSet())
        assertEquals(4, ids.size)
        assertEquals(0, reader.remaining)
    }

    @Test
    fun coordinatorStopAndRevokeSendsStopAnimsRevokePermissionsAndReleasesControls() {
        val store = SceneStore()
        val selfId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val anim1 = UUID.randomUUID()
        val anim2 = UUID.randomUUID()
        val animSourceObj = UUID.randomUUID()
        val grantedScriptObj = UUID.randomUUID()

        store.applyAvatarAnimation(selfId, listOf(anim1, anim2), listOf(animSourceObj))
        // Seed self avatar and 2 worn attachments in SceneStore
        store.putForTest(
            SimObject(
                localId = 100L,
                fullId = selfId,
                parentId = 0L,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.45f, 0.6f, 1.8f),
            ),
        )
        store.putForTest(
            SimObject(
                localId = 201L,
                fullId = UUID.randomUUID(),
                parentId = 100L,
                pcode = 9,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.2f, 0.2f, 0.2f),
            ),
        )
        store.putForTest(
            SimObject(
                localId = 202L,
                fullId = UUID.randomUUID(),
                parentId = 100L,
                pcode = 9,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.2f, 0.2f, 0.2f),
            ),
        )

        val sentPackets = mutableListOf<Outgoing>()
        val sentAnimBatches = mutableListOf<List<Pair<UUID, Boolean>>>()
        var releasedControls = 0
        var rebaked = 0
        var syncedAttachments = 0
        var connected = true
        val controls = ScriptControlState(capturedMask = AgentControl.AT_POS or AgentControl.ML_LBUTTON_DOWN)

        val coordinator = AvatarHealthCoordinator(
            scene = store,
            isConnected = { connected },
            agentIdProvider = { selfId },
            sessionIdProvider = { sessionId },
            scriptControlsProvider = { controls },
            sendPacket = { sentPackets += it },
            sendAnimations = { sentAnimBatches += it },
            releaseScriptControls = { releasedControls++ },
            rebakeAvatarTextures = { rebaked++ },
            syncWornAttachments = { syncedAttachments++ },
            logSystem = {},
        )
        coordinator.recordGrantedScriptObject(grantedScriptObj)

        val snap = coordinator.snapshot()
        assertEquals(2, snap.activeAnimationCount)
        assertEquals(1, snap.animatingObjectCount)
        assertEquals(2, snap.capturedControlCount)
        assertEquals(1, snap.grantedScriptObjectCount)

        // 1. Stop Avatar Animations
        val stopRes = coordinator.stopAvatarAnimations()
        assertTrue(stopRes.success)
        assertEquals(2, stopRes.stoppedAnimations)
        assertEquals(listOf(anim1 to false, anim2 to false), sentAnimBatches.last())

        // 2. Stop Animations & Revoke Permissions
        val revokeRes = coordinator.stopAnimationsAndRevokePermissions()
        assertTrue(revokeRes.success)
        assertEquals(2, revokeRes.stoppedAnimations)
        assertEquals(2, revokeRes.revokedObjects)
        assertTrue(revokeRes.releasedControls)
        assertEquals(1, releasedControls)

        val revokePackets = sentPackets.filter { it.id == Msg.RevokePermissions }
        assertEquals(2, revokePackets.size)
        val revokedIds = revokePackets.map { pkt ->
            val r = WireReader(pkt.body)
            assertEquals(selfId, r.uuid())
            assertEquals(sessionId, r.uuid())
            r.uuid()
        }.toSet()
        assertEquals(setOf(animSourceObj, grantedScriptObj), revokedIds)

        // 3. Refresh Attachments
        val attachRes = coordinator.refreshAttachments()
        assertTrue(attachRes.success)
        assertEquals(2, attachRes.refreshedAttachments)
        assertEquals(1, syncedAttachments)
        assertTrue(sentPackets.any { it.id == Msg.RequestMultipleObjects })

        // 4. Force Appearance Update
        val bakeRes = coordinator.forceAppearanceUpdate()
        assertTrue(bakeRes.success)
        assertTrue(bakeRes.rebakedAppearance)
        assertEquals(1, rebaked)

        // 5. Full Avatar Reset runs all steps including skeleton callback
        var skeletonResetCalls = 0
        val fullRes = coordinator.fullAvatarReset { skeletonResetCalls++ }
        assertTrue(fullRes.success)
        assertEquals(1, skeletonResetCalls)
        assertEquals(2, releasedControls)
        assertEquals(2, rebaked)

        // 6. Offline safety: never crashes and reports offline clearly
        connected = false
        val offlineStop = coordinator.stopAvatarAnimations()
        assertFalse(offlineStop.success)
        assertTrue(offlineStop.offline)
        val offlineRevoke = coordinator.stopAnimationsAndRevokePermissions()
        assertFalse(offlineRevoke.success)
        assertTrue(offlineRevoke.offline)
        val offlineFull = coordinator.fullAvatarReset { skeletonResetCalls++ }
        assertFalse(offlineFull.success)
        assertTrue(offlineFull.offline)
        assertEquals(2, skeletonResetCalls)
    }

    @Test
    fun animationPlayerClearAndAvatarRigResetWorkspaceRestoreRestBindPose() {
        val player = AnimationPlayer()
        val animId = UUID.randomUUID()
        player.syncActive(listOf(animId), nowSec = 1.0f)
        assertEquals(setOf(animId), player.trackIds())
        player.clear()
        assertTrue(player.trackIds().isEmpty())

        val ws = AvatarPoseWorkspace()
        val deformed = AvatarRig.computePoseInto(
            workspace = ws,
            avatarScaleZ = 1.8f,
            jointPosOverrides = mapOf("mHead" to Vec3(0f, 0f, 0.9f)),
            poserOverrides = mapOf("mChest" to Quat.fromAxisAngle(Vec3(0f, 0f, 1f), 1.0f)),
        )
        val deformedHead = deformed.jointPosition("mHead")

        val reset = AvatarRig.resetWorkspaceToBindPose(workspace = ws, avatarScaleZ = 1.8f)
        val restHead = reset.jointPosition("mHead")
        val baselineWs = AvatarPoseWorkspace()
        val baseline = AvatarRig.computePoseInto(workspace = baselineWs, avatarScaleZ = 1.8f)
        val baselineHead = baseline.jointPosition("mHead")

        assertTrue(
            "Deformed head Z (${deformedHead.z}) should differ from rest head Z (${restHead.z})",
            kotlin.math.abs(deformedHead.z - restHead.z) > 0.1f,
        )
        assertEquals(baselineHead.x, restHead.x, 1e-4f)
        assertEquals(baselineHead.y, restHead.y, 1e-4f)
        assertEquals(baselineHead.z, restHead.z, 1e-4f)
    }

    @Test
    fun sceneStorePreservesPerAnimationSourcePairingAndTracksBounded100EntryHistory() {
        val store = SceneStore()
        val avatarId = UUID.randomUUID()
        val animA = UUID.randomUUID()
        val animB = UUID.randomUUID()
        val animC = UUID.randomUUID()
        val objA = UUID.randomUUID()
        val objB = UUID.randomUUID()

        // Duplicate source object across two animations + one animation with missing/null source
        store.applyAvatarAnimation(
            avatarId = avatarId,
            animations = listOf(animA, animB, animC),
            animationSources = listOf(objA, objA, Messages.NULL_UUID),
            animationSequences = listOf(animA to 10, animB to 11, animC to 12),
            timestampMs = 1_000L,
        )
        val appearance = store.avatarAppearance(avatarId)!!
        assertEquals(3, appearance.animationEntries.size)
        assertEquals(animA, appearance.animationEntries[0].animationId)
        assertEquals(10, appearance.animationEntries[0].sequenceId)
        assertEquals(objA, appearance.animationEntries[0].sourceObjectId)
        assertEquals(animB, appearance.animationEntries[1].animationId)
        assertEquals(objA, appearance.animationEntries[1].sourceObjectId)
        assertEquals(animC, appearance.animationEntries[2].animationId)
        assertEquals(null, appearance.animationEntries[2].sourceObjectId)
        // Deduplicated sources list remains preserved for aggregate callers
        assertEquals(listOf(objA), appearance.animationSources)

        val history1 = store.recentAvatarAnimations(avatarId)
        assertEquals(3, history1.size)
        assertTrue(history1.all { it.active && it.startedAtMs == 1_000L })

        // Follow-up packet stops animA, keeps animB active, and starts a new anim from objB
        val animD = UUID.randomUUID()
        store.applyAvatarAnimation(
            avatarId = avatarId,
            animations = listOf(animB, animD),
            animationSources = listOf(objA, objB),
            animationSequences = listOf(animB to 11, animD to 13),
            timestampMs = 2_500L,
        )
        val history2 = store.recentAvatarAnimations(avatarId)
        assertEquals(4, history2.size)
        // Newest-first: animD should be at index 0
        assertEquals(animD, history2[0].animationId)
        assertEquals(objB, history2[0].sourceObjectId)
        assertEquals(2_500L, history2[0].startedAtMs)
        assertTrue(history2[0].active)

        val byId = history2.associateBy { it.animationId }
        assertFalse(byId.getValue(animA).active)
        assertEquals(objA, byId.getValue(animA).sourceObjectId)
        assertTrue(byId.getValue(animB).active)
        assertEquals(1_000L, byId.getValue(animB).startedAtMs)
        assertFalse(byId.getValue(animC).active)

        // Eviction beyond 100 entries drops oldest entries and preserves newest 100
        val freshStore = SceneStore()
        val ids = (1..120).map { UUID.randomUUID() }
        for ((idx, id) in ids.withIndex()) {
            freshStore.applyAvatarAnimation(
                avatarId = avatarId,
                animations = listOf(id),
                animationSources = listOf(objA),
                animationSequences = listOf(id to (idx + 1)),
                timestampMs = 10_000L + idx * 100L,
            )
        }
        val bounded = freshStore.recentAvatarAnimations(avatarId)
        assertEquals(SceneStore.MAX_RECENT_ANIMATION_HISTORY, bounded.size)
        assertEquals(ids.last(), bounded.first().animationId)
        assertTrue(bounded.first().active)
        assertEquals(ids[20], bounded.last().animationId)
        assertFalse(bounded.last().active)
        assertTrue("Oldest 20 entries must be evicted", bounded.none { it.animationId == ids.first() })
    }

    @Test
    fun coordinatorSingleItemStopAndRevokeTargetsOnlySelectedAnimationAndSource() {
        val store = SceneStore()
        val selfId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val aoAnim = UUID.randomUUID()
        val stuckAnim = UUID.randomUUID()
        val aoObj = UUID.randomUUID()
        val danceBallObj = UUID.randomUUID()
        val otherGrantedObj = UUID.randomUUID()

        store.applyAvatarAnimation(
            avatarId = selfId,
            animations = listOf(aoAnim, stuckAnim),
            animationSources = listOf(aoObj, danceBallObj),
            animationSequences = listOf(aoAnim to 1, stuckAnim to 2),
            timestampMs = 5_000L,
        )

        val sentPackets = mutableListOf<Outgoing>()
        val sentAnimBatches = mutableListOf<List<Pair<UUID, Boolean>>>()
        var releasedControls = 0
        var connected = true

        val coordinator = AvatarHealthCoordinator(
            scene = store,
            isConnected = { connected },
            agentIdProvider = { selfId },
            sessionIdProvider = { sessionId },
            scriptControlsProvider = { ScriptControlState() },
            sendPacket = { sentPackets += it },
            sendAnimations = { sentAnimBatches += it },
            releaseScriptControls = { releasedControls++ },
            rebakeAvatarTextures = {},
            syncWornAttachments = {},
            logSystem = {},
        )
        coordinator.recordGrantedScriptObject(danceBallObj)
        coordinator.recordGrantedScriptObject(otherGrantedObj)

        // 1. stopSingleAnimation stops only stuckAnim and leaves aoAnim active
        val stopRes = coordinator.stopSingleAnimation(stuckAnim)
        assertTrue(stopRes.success)
        assertEquals(1, stopRes.stoppedAnimations)
        assertEquals(0, stopRes.revokedObjects)
        assertEquals(listOf(listOf(stuckAnim to false)), sentAnimBatches)
        assertTrue(sentPackets.isEmpty())
        assertEquals(0, releasedControls)

        val afterStop = store.recentAvatarAnimations(selfId).associateBy { it.animationId }
        assertFalse(afterStop.getValue(stuckAnim).active)
        assertTrue("Unrelated AO animation must remain active", afterStop.getValue(aoAnim).active)

        // 2. stopAndRevokeAnimationSource revokes ONLY danceBallObj and leaves otherGrantedObj intact
        sentAnimBatches.clear()
        val revokeRes = coordinator.stopAndRevokeAnimationSource(stuckAnim, danceBallObj)
        assertTrue(revokeRes.success)
        assertEquals(1, revokeRes.stoppedAnimations)
        assertEquals(1, revokeRes.revokedObjects)
        assertEquals(listOf(listOf(stuckAnim to false)), sentAnimBatches)
        assertEquals(1, sentPackets.size)
        assertEquals(Msg.RevokePermissions, sentPackets[0].id)
        val r = WireReader(sentPackets[0].body)
        assertEquals(selfId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(danceBallObj, r.uuid())
        assertEquals(0, releasedControls)
        assertEquals(1, coordinator.snapshot().grantedScriptObjectCount)

        // 3. stopAndRevokeAnimationSource with null source stops animation without sending RevokePermissions
        sentAnimBatches.clear()
        sentPackets.clear()
        val unknownSourceRes = coordinator.stopAndRevokeAnimationSource(aoAnim, null)
        assertTrue(unknownSourceRes.success)
        assertEquals(1, unknownSourceRes.stoppedAnimations)
        assertEquals(0, unknownSourceRes.revokedObjects)
        assertEquals(listOf(listOf(aoAnim to false)), sentAnimBatches)
        assertTrue(sentPackets.isEmpty())

        // 4. Offline safety
        connected = false
        sentAnimBatches.clear()
        sentPackets.clear()
        val offlineStop = coordinator.stopSingleAnimation(stuckAnim)
        assertFalse(offlineStop.success)
        assertTrue(offlineStop.offline)
        val offlineRevoke = coordinator.stopAndRevokeAnimationSource(stuckAnim, danceBallObj)
        assertFalse(offlineRevoke.success)
        assertTrue(offlineRevoke.offline)
        assertTrue(sentAnimBatches.isEmpty())
        assertTrue(sentPackets.isEmpty())
    }

    @Test
    fun applyAvatarAnimationSkipsHistoryWhenRecordHistoryFalse() {
        val store = SceneStore()
        val remoteId = UUID.randomUUID()
        val animA = UUID.randomUUID()
        val animB = UUID.randomUUID()
        val sourceObj = UUID.randomUUID()

        store.applyAvatarAnimation(
            avatarId = remoteId,
            animations = listOf(animA, animB),
            animationSources = listOf(sourceObj, Messages.NULL_UUID),
            animationSequences = listOf(animA to 7, animB to 8),
            timestampMs = 4_000L,
            recordHistory = false,
        )

        val appearance = store.avatarAppearance(remoteId)
        assertNotNull("Active appearance must still update when recordHistory is false", appearance)
        assertEquals(listOf(animA, animB), appearance!!.animations)
        assertEquals(listOf(sourceObj), appearance.animationSources)
        assertEquals(2, appearance.animationEntries.size)
        assertEquals(7, appearance.animationEntries[0].sequenceId)
        assertEquals(sourceObj, appearance.animationEntries[0].sourceObjectId)
        assertTrue(
            "recentAvatarAnimations must remain empty when recordHistory is false",
            store.recentAvatarAnimations(remoteId).isEmpty(),
        )
    }

    @Test
    fun killObjectEvictsDepartedAvatarRecentAnimationHistory() {
        val store = SceneStore()
        val departedLocalId = 42L
        val departedId = UUID.randomUUID()
        val selfLocalId = 43L
        val selfId = UUID.randomUUID()
        val animA = UUID.randomUUID()
        val animB = UUID.randomUUID()

        store.putForTest(
            SimObject(
                localId = departedLocalId,
                fullId = departedId,
                pcode = PCode.AVATAR,
            ),
        )
        store.putForTest(
            SimObject(
                localId = selfLocalId,
                fullId = selfId,
                pcode = PCode.AVATAR,
            ),
        )
        store.applyAvatarAnimation(avatarId = departedId, animations = listOf(animA), timestampMs = 1_000L)
        store.applyAvatarAnimation(avatarId = selfId, animations = listOf(animB), timestampMs = 1_000L)
        assertEquals(1, store.recentAvatarAnimations(departedId).size)
        assertEquals(1, store.recentAvatarAnimations(selfId).size)

        val revBeforeKill = store.appearanceRevision.value
        val killBody = WireWriter().u8(1).u32(departedLocalId).toByteArray()
        val _ = store.process(Received(Msg.KillObject, killBody))

        assertNull(store.get(departedLocalId))
        assertNull(store.avatarAppearance(departedId))
        assertTrue(
            "ObjectChange.Killed must remove departed avatar's recent animation history",
            store.recentAvatarAnimations(departedId).isEmpty(),
        )
        assertTrue("Killing avatar with animation state must bump appearanceRevision", store.appearanceRevision.value > revBeforeKill)
        assertEquals(1, store.recentAvatarAnimations(selfId).size)
    }

    @Test
    fun clearRecentAvatarAnimationsClearsHistoryAndBumpsRevision() {
        val store = SceneStore()
        val selfId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val animA = UUID.randomUUID()
        val animB = UUID.randomUUID()

        store.applyAvatarAnimation(avatarId = selfId, animations = listOf(animA), timestampMs = 1_000L)
        store.applyAvatarAnimation(avatarId = otherId, animations = listOf(animB), timestampMs = 1_000L)
        assertEquals(1, store.recentAvatarAnimations(selfId).size)
        assertEquals(1, store.recentAvatarAnimations(otherId).size)

        val revBefore = store.appearanceRevision.value
        store.clearRecentAvatarAnimations()

        assertTrue(store.recentAvatarAnimations(selfId).isEmpty())
        assertTrue(store.recentAvatarAnimations(otherId).isEmpty())
        assertTrue(
            "clearRecentAvatarAnimations must increment appearanceRevision",
            store.appearanceRevision.value > revBefore,
        )
        assertNotNull("Clearing history must keep active avatarAppearance intact", store.avatarAppearance(selfId))
    }

    @Test
    fun trimRecentAvatarAnimationsRetainsActiveAndEvictsInactive() {
        val store = SceneStore()
        val selfId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val activeAnim = UUID.randomUUID()
        val stoppedAnim = UUID.randomUUID()
        val otherStoppedAnim = UUID.randomUUID()

        store.applyAvatarAnimation(
            avatarId = selfId,
            animations = listOf(activeAnim, stoppedAnim),
            timestampMs = 1_000L,
        )
        store.applyAvatarAnimation(
            avatarId = selfId,
            animations = listOf(activeAnim),
            timestampMs = 2_000L,
        )
        store.applyAvatarAnimation(
            avatarId = otherId,
            animations = listOf(otherStoppedAnim),
            timestampMs = 1_000L,
        )
        store.applyAvatarAnimation(
            avatarId = otherId,
            animations = emptyList(),
            timestampMs = 2_000L,
        )

        assertEquals(2, store.recentAvatarAnimations(selfId).size)
        assertEquals(1, store.recentAvatarAnimations(otherId).size)

        val revBeforeTrim = store.appearanceRevision.value
        store.trimRecentAvatarAnimations()

        val selfAfterTrim = store.recentAvatarAnimations(selfId)
        assertEquals(1, selfAfterTrim.size)
        assertEquals(activeAnim, selfAfterTrim.single().animationId)
        assertTrue(selfAfterTrim.single().active)
        assertTrue(
            "All-inactive avatar history must be evicted on aggressive trim",
            store.recentAvatarAnimations(otherId).isEmpty(),
        )
        assertTrue(
            "trimRecentAvatarAnimations must increment appearanceRevision when inactive entries are removed",
            store.appearanceRevision.value > revBeforeTrim,
        )
        assertNotNull("Trimming history must keep active avatarAppearance intact", store.avatarAppearance(selfId))

        val revAfterFirstTrim = store.appearanceRevision.value
        store.trimRecentAvatarAnimations()
        assertEquals(
            "trimRecentAvatarAnimations must not bump appearanceRevision when no entries are removed",
            revAfterFirstTrim,
            store.appearanceRevision.value,
        )
        assertEquals(listOf(activeAnim), store.recentAvatarAnimations(selfId).map { it.animationId })
    }

    private fun testFolder(
        id: UUID,
        parentId: UUID,
        name: String,
        typeDefault: Int,
    ): InventoryFolder = InventoryFolder(
        id = id,
        parentId = parentId,
        name = name,
        typeDefault = typeDefault,
        version = 1,
    )

    @Test
    fun resolveCharacterTestStarterFolderMatchesExactSlNamesAndDeterministicOpenSimFallbacks() {
        val libRoot = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val initialOutfitsId = UUID.randomUUID()
        val classicCategoryId = UUID.randomUUID()
        val meshCategoryId = UUID.randomUUID()
        val slMaleId = UUID.randomUUID()
        val slFemaleId = UUID.randomUUID()
        val meshMaleId = UUID.randomUUID()
        val classicFemaleId = UUID.randomUUID()
        val classicMaleId = UUID.randomUUID()
        val fantasyDragonId = UUID.randomUUID()

        fun buildState(extraFolders: List<InventoryFolder>): InventoryState {
            val baseFolders = listOf(
                testFolder(id = libRoot, parentId = Messages.NULL_UUID, name = "Library", typeDefault = 8),
                testFolder(id = clothingId, parentId = libRoot, name = "Clothing", typeDefault = 5),
                testFolder(id = initialOutfitsId, parentId = clothingId, name = "Initial Outfits", typeDefault = -1),
                testFolder(id = classicCategoryId, parentId = initialOutfitsId, name = "Classic", typeDefault = -1),
                testFolder(id = meshCategoryId, parentId = initialOutfitsId, name = "Mesh", typeDefault = -1),
            ) + extraFolders
            return InventoryState(
                libraryRootId = libRoot,
                folders = baseFolders.associateBy { it.id },
                loaded = baseFolders.map { it.id }.toSet(),
            )
        }

        // 1. Exact canonical Second Life names win over other matching folders
        val slState = buildState(
            listOf(
                testFolder(id = meshMaleId, parentId = meshCategoryId, name = "Alpha Male Mesh", typeDefault = 47),
                testFolder(id = slMaleId, parentId = initialOutfitsId, name = "Male Shape & Outfit", typeDefault = 47),
                testFolder(id = slFemaleId, parentId = initialOutfitsId, name = "Female Shape & Outfit", typeDefault = 47),
                testFolder(id = classicFemaleId, parentId = classicCategoryId, name = "Classic Female Starter", typeDefault = 47),
            ),
        )
        assertEquals(slMaleId, slState.resolveCharacterTestStarterFolder(CharacterTestGender.MALE)?.id)
        assertEquals(slFemaleId, slState.resolveCharacterTestStarterFolder(CharacterTestGender.FEMALE)?.id)

        // 2. OpenSim fallback: exact SL names absent -> Classic gender-matched folder wins over Mesh, and "Female" never matches MALE
        val openSimState = buildState(
            listOf(
                testFolder(id = meshMaleId, parentId = meshCategoryId, name = "Alpha Male Mesh", typeDefault = 47),
                testFolder(id = classicFemaleId, parentId = classicCategoryId, name = "Ruth Female Default", typeDefault = 47),
                testFolder(id = classicMaleId, parentId = classicCategoryId, name = "Classic Man Starter", typeDefault = 47),
            ),
        )
        assertEquals(classicMaleId, openSimState.resolveCharacterTestStarterFolder(CharacterTestGender.MALE)?.id)
        assertEquals(classicFemaleId, openSimState.resolveCharacterTestStarterFolder(CharacterTestGender.FEMALE)?.id)

        // 3. Word-boundary guard: only a female folder present -> MALE must return null (not match "male" inside "female")
        val femaleOnlyState = buildState(
            listOf(
                testFolder(id = classicFemaleId, parentId = classicCategoryId, name = "Classic Female Starter", typeDefault = 47),
            ),
        )
        assertNull(femaleOnlyState.resolveCharacterTestStarterFolder(CharacterTestGender.MALE))
        assertEquals(classicFemaleId, femaleOnlyState.resolveCharacterTestStarterFolder(CharacterTestGender.FEMALE)?.id)

        // 4. Missing starter folders -> returns null
        val noMatchState = buildState(
            listOf(
                testFolder(id = fantasyDragonId, parentId = initialOutfitsId, name = "Dragon", typeDefault = 47),
            ),
        )
        assertNull(noMatchState.resolveCharacterTestStarterFolder(CharacterTestGender.MALE))
        assertNull(noMatchState.resolveCharacterTestStarterFolder(CharacterTestGender.FEMALE))
    }

    @Test
    fun runCharacterTestFetchesUnloadedLibraryFoldersBacksUpReplacesCofResetsSkeletonAndRebakes() = runBlocking {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val animId = UUID.randomUUID()
        val sourceObj = UUID.randomUUID()
        scene.applyAvatarAnimation(selfId, listOf(animId), listOf(sourceObj))

        val libRoot = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val initialOutfitsId = UUID.randomUUID()
        val femaleStarterId = UUID.randomUUID()

        // Start with only an unloaded Library root so progressive fetching must load Library -> Clothing -> Initial Outfits
        var currentInv = InventoryState(
            libraryRootId = libRoot,
            folders = mapOf(
                libRoot to testFolder(id = libRoot, parentId = Messages.NULL_UUID, name = "Library", typeDefault = 8),
            ),
            loaded = emptySet(),
        )
        val events = mutableListOf<String>()
        val fetchedBatches = mutableListOf<List<UUID>>()
        var wornArgs: Triple<UUID, Boolean, Boolean>? = null

        val coordinator = AvatarHealthCoordinator(
            scene = scene,
            isConnected = { true },
            agentIdProvider = { selfId },
            sessionIdProvider = { sessionId },
            scriptControlsProvider = { ScriptControlState() },
            sendPacket = { pkt -> if (pkt.id == Msg.RevokePermissions) events += "revoke" },
            sendAnimations = { events += "stop_anims" },
            releaseScriptControls = { events += "release_controls" },
            rebakeAvatarTextures = { events += "rebake" },
            syncWornAttachments = {},
            logSystem = {},
            inventoryProvider = { currentInv },
            fetchInventoryFolders = { ids ->
                val batch = ids.toList()
                fetchedBatches += batch
                events += "fetch:${batch.size}"
                val newFolders = currentInv.folders.toMutableMap()
                val newLoaded = currentInv.loaded.toMutableSet()
                for (id in batch) {
                    val _ = newLoaded.add(id)
                    when (id) {
                        libRoot -> {
                            newFolders[clothingId] = testFolder(id = clothingId, parentId = libRoot, name = "Clothing", typeDefault = 5)
                        }

                        clothingId -> {
                            newFolders[initialOutfitsId] = testFolder(id = initialOutfitsId, parentId = clothingId, name = "Initial Outfits", typeDefault = -1)
                        }

                        initialOutfitsId -> {
                            newFolders[femaleStarterId] = testFolder(id = femaleStarterId, parentId = initialOutfitsId, name = "Female Shape & Outfit", typeDefault = 47)
                        }
                    }
                }
                currentInv = currentInv.copy(folders = newFolders, loaded = newLoaded)
            },
            saveCurrentOutfitResult = { name ->
                events += "backup:$name"
                SaveOutfitResult.Success(folderId = UUID.randomUUID(), outfitName = name, linkedItemCount = 6)
            },
            wearOutfitFolderResult = { folderId, replace, includeGestures ->
                events += "wear:$replace:$includeGestures"
                wornArgs = Triple(folderId, replace, includeGestures)
                OutfitActionResult.Success(itemCount = 4)
            },
            currentTimeMillis = { 1_735_600_000_000L },
        )

        val result = coordinator.runCharacterTest(
            gender = CharacterTestGender.FEMALE,
            saveBackupFirst = true,
            onResetSkeleton = { events += "reset_skeleton" },
        )

        assertTrue(result.success)
        assertTrue(result.rebakedAppearance)
        assertEquals(listOf(listOf(libRoot), listOf(clothingId), listOf(initialOutfitsId)), fetchedBatches)
        assertEquals(Triple(femaleStarterId, true, false), wornArgs)
        val outcome = result.outcome as AvatarHealthOutcome.CharacterTestCompletedWithBackup
        assertEquals(CharacterTestGender.FEMALE, outcome.gender)
        assertEquals("Female Shape & Outfit", outcome.starterFolderName)
        assertTrue(outcome.backupOutfitName.startsWith("Pre-Reset Backup "))

        // Verify exact pipeline ordering: fetch -> stop/revoke -> backup -> wear -> reset_skeleton -> rebake
        val backupIdx = events.indexOfFirst { it.startsWith("backup:") }
        val wearIdx = events.indexOf("wear:true:false")
        val skeletonIdx = events.indexOf("reset_skeleton")
        val rebakeIdx = events.indexOf("rebake")
        assertTrue("stop_anims must run before backup", events.indexOf("stop_anims") in 0 until backupIdx)
        assertTrue("backup must run before wear", backupIdx in 0 until wearIdx)
        assertTrue("wear must run before skeleton reset", wearIdx in 0 until skeletonIdx)
        assertTrue("skeleton reset must run before rebake", skeletonIdx in 0 until rebakeIdx)
    }

    @Test
    fun runCharacterTestHandlesNoBackupRlvaBlockBackupFailureMissingStarterAndOffline() = runBlocking {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val libRoot = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val initialOutfitsId = UUID.randomUUID()
        val maleStarterId = UUID.randomUUID()

        val loadedMaleInv = InventoryState(
            libraryRootId = libRoot,
            folders = mapOf(
                libRoot to testFolder(id = libRoot, parentId = Messages.NULL_UUID, name = "Library", typeDefault = 8),
                clothingId to testFolder(id = clothingId, parentId = libRoot, name = "Clothing", typeDefault = 5),
                initialOutfitsId to testFolder(id = initialOutfitsId, parentId = clothingId, name = "Initial Outfits", typeDefault = -1),
                maleStarterId to testFolder(id = maleStarterId, parentId = initialOutfitsId, name = "Male Shape & Outfit", typeDefault = 47),
            ),
            loaded = setOf(libRoot, clothingId, initialOutfitsId, maleStarterId),
        )

        var connected = true
        var inv = loadedMaleInv
        var backupCalls = 0
        var wearCalls = 0
        var skeletonCalls = 0
        var rebakeCalls = 0
        var backupBehavior: () -> SaveOutfitResult = {
            SaveOutfitResult.Success(UUID.randomUUID(), "Pre-Reset Backup", 5)
        }
        var wearBehavior: () -> OutfitActionResult = { OutfitActionResult.Success(4) }

        val coordinator = AvatarHealthCoordinator(
            scene = scene,
            isConnected = { connected },
            agentIdProvider = { selfId },
            sessionIdProvider = { sessionId },
            scriptControlsProvider = { ScriptControlState() },
            sendPacket = {},
            sendAnimations = {},
            releaseScriptControls = {},
            rebakeAvatarTextures = { rebakeCalls++ },
            syncWornAttachments = {},
            logSystem = {},
            inventoryProvider = { inv },
            saveCurrentOutfitResult = {
                backupCalls++
                backupBehavior()
            },
            wearOutfitFolderResult = { _, _, _ ->
                wearCalls++
                wearBehavior()
            },
        )

        // 1. Without backup -> skips saveCurrentOutfitResult
        val noBackupRes = coordinator.runCharacterTest(
            gender = CharacterTestGender.MALE,
            saveBackupFirst = false,
            onResetSkeleton = { skeletonCalls++ },
        )
        assertTrue(noBackupRes.success)
        assertEquals(0, backupCalls)
        assertEquals(1, wearCalls)
        assertEquals(1, skeletonCalls)
        assertEquals(1, rebakeCalls)
        assertEquals(
            AvatarHealthOutcome.CharacterTestCompleted(CharacterTestGender.MALE, "Male Shape & Outfit"),
            noBackupRes.outcome,
        )

        // 2. Backup fails -> aborts without replacing COF
        backupBehavior = { SaveOutfitResult.Failed(SessionNoticeReason.NotConnected) }
        val backupFailRes = coordinator.runCharacterTest(
            gender = CharacterTestGender.MALE,
            saveBackupFirst = true,
            onResetSkeleton = { skeletonCalls++ },
        )
        assertFalse(backupFailRes.success)
        assertEquals(1, backupCalls)
        assertEquals(1, wearCalls)
        assertEquals(1, skeletonCalls)
        assertEquals(AvatarHealthOutcome.CharacterTestBackupFailed(CharacterTestGender.MALE), backupFailRes.outcome)

        // 3. RLVa blocks replacement -> reports CharacterTestBlockedByRlva without skeleton reset/rebake
        backupBehavior = { SaveOutfitResult.Success(UUID.randomUUID(), "Pre-Reset Backup", 5) }
        wearBehavior = { OutfitActionResult.BlockedByRlva("Locked by @remoutfit=n") }
        val rlvaRes = coordinator.runCharacterTest(
            gender = CharacterTestGender.MALE,
            saveBackupFirst = false,
            onResetSkeleton = { skeletonCalls++ },
        )
        assertFalse(rlvaRes.success)
        assertEquals(2, wearCalls)
        assertEquals(1, skeletonCalls)
        assertEquals(1, rebakeCalls)
        assertEquals(
            AvatarHealthOutcome.CharacterTestBlockedByRlva(CharacterTestGender.MALE, "Locked by @remoutfit=n"),
            rlvaRes.outcome,
        )

        // 4. Missing female starter folder -> does not back up or replace COF
        val missingRes = coordinator.runCharacterTest(
            gender = CharacterTestGender.FEMALE,
            saveBackupFirst = true,
            onResetSkeleton = { skeletonCalls++ },
        )
        assertFalse(missingRes.success)
        assertEquals(1, backupCalls)
        assertEquals(2, wearCalls)
        assertEquals(AvatarHealthOutcome.CharacterTestStarterFolderMissing(CharacterTestGender.FEMALE), missingRes.outcome)

        // 5. Offline -> returns Offline immediately
        connected = false
        val offlineRes = coordinator.runCharacterTest(
            gender = CharacterTestGender.MALE,
            saveBackupFirst = true,
            onResetSkeleton = { skeletonCalls++ },
        )
        assertFalse(offlineRes.success)
        assertTrue(offlineRes.offline)
        assertEquals(AvatarHealthOutcome.Offline, offlineRes.outcome)
    }
}
