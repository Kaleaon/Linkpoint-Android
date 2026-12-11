package app.linkpoint.core

import app.linkpoint.core.image.EquirectangularStitcher
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.AnimationPlayer
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerParityTest {

    @Test
    fun animDecoderRoundTripAndKeyframeSampling() {
        val rot90 = Quat(0f, 0f, 0.70710677f, 0.70710677f)
        val original = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 2.0f,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = 2.0f,
            loop = true,
            easeInDuration = 0.25f,
            easeOutDuration = 0.25f,
            handPose = 1,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mTorso",
                    priority = 4,
                    rotations = listOf(
                        KeyframeAnim.RotKey(0f, Quat.IDENTITY),
                        KeyframeAnim.RotKey(2.0f, rot90),
                    ),
                    positions = listOf(
                        KeyframeAnim.PosKey(0f, Vec3(0f, 0f, 0f)),
                        KeyframeAnim.PosKey(2.0f, Vec3(0f, 0f, 0.4f)),
                    ),
                ),
            ),
        )

        val encoded = AnimDecoder.encode(original)
        val decoded = AnimDecoder.decode(encoded)

        assertEquals(4, decoded.basePriority)
        assertEquals(2.0f, decoded.duration, 1e-4f)
        assertTrue(decoded.loop)
        assertEquals(1, decoded.joints.size)
        assertEquals("mTorso", decoded.joints[0].name)

        val midPos = decoded.samplePosition(decoded.joints[0], 1.0f)!!
        assertEquals(0.2f, midPos.z, 0.02f)

        val midRot = decoded.sampleRotation(decoded.joints[0], 1.0f)!!
        assertTrue(midRot.z > 0.25f && midRot.z < 0.55f)
    }

    @Test
    fun animationPlayerPriorityOverridesLowerTrack() {
        val lowId = UUID.randomUUID()
        val highId = UUID.randomUUID()
        val lowAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 1,
            duration = 1f,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = 1f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mHead",
                    priority = 1,
                    rotations = listOf(KeyframeAnim.RotKey(0f, Quat(0f, 0f, 0.5f, 0.8660254f))),
                    positions = emptyList(),
                ),
            ),
        )
        val highAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 1f,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = 1f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mHead",
                    priority = 4,
                    rotations = listOf(KeyframeAnim.RotKey(0f, Quat(0.70710677f, 0f, 0f, 0.70710677f))),
                    positions = emptyList(),
                ),
            ),
        )

        val player = AnimationPlayer()
        player.syncActive(listOf(lowId, highId), nowSec = 0f)
        val pose = player.evaluate(nowSec = 0.5f) { id ->
            when (id) {
                lowId -> lowAnim
                highId -> highAnim
                else -> null
            }
        }

        val headRot = pose.rotations["mHead"]
        assertNotNull(headRot)
        assertTrue("Higher priority track should dominate mHead rotation", headRot!!.x > 0.65f)
    }

    @Test
    fun visualParamsMorphsCollisionVolumesAndRoundTripsSliders() {
        val base = VisualParams.defaultParams()
        val breastSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_BREAST_SIZE }
        val updated = VisualParams.writeSlider(base, breastSpec, 0.95f)
        assertEquals(0.95f, VisualParams.readSlider(updated, breastSpec), 0.02f)

        val morph = VisualParams.decode(updated)
        val pecScale = morph.scaleFor("LEFT_PEC")
        assertTrue("Increasing chest slider should expand LEFT_PEC collision volume", pecScale.x > 1.25f)
    }

    @Test
    fun visualParamsWireIndicesAndPayloadCountMatchAvatarLad() {
        assertEquals(253, VisualParams.STANDARD_PARAM_COUNT)
        assertEquals(253, VisualParams.defaultParams().size)

        assertEquals(25, VisualParams.IDX_HEIGHT)
        assertEquals(26, VisualParams.IDX_BODY_THICKNESS)
        assertEquals(101, VisualParams.IDX_BODY_FAT)
        assertEquals(28, VisualParams.IDX_SHOULDER_WIDTH)
        assertEquals(29, VisualParams.IDX_HIP_WIDTH)
        assertEquals(30, VisualParams.IDX_TORSO_LENGTH)
        assertEquals(125, VisualParams.IDX_LEG_LENGTH)
        assertEquals(126, VisualParams.IDX_ARM_LENGTH)
        assertEquals(120, VisualParams.IDX_HEAD_SIZE)
        assertEquals(148, VisualParams.IDX_NECK_LENGTH)
        assertEquals(121, VisualParams.IDX_NECK_THICKNESS)
        assertEquals(35, VisualParams.IDX_BREAST_SIZE)
        assertEquals(60, VisualParams.IDX_BELLY_SIZE)
        assertEquals(165, VisualParams.IDX_BUTT_SIZE)
        assertEquals(117, VisualParams.IDX_HAND_SIZE)
        assertEquals(85, VisualParams.IDX_FOOT_SIZE)
        assertEquals(179, VisualParams.IDX_WAIST_HEIGHT)
        assertEquals(252, VisualParams.IDX_HOVER)

        // UI slider IDs stay stable for Compose test tags while paramIndex uses aligned wire indices.
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val hoverSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HOVER }
        assertEquals(33, heightSpec.id)
        assertEquals(50, hoverSpec.id)
    }

    @Test
    fun visualParamsHoverDecodingHeightScaleAndShortArrayFallback() {
        val neutral = ByteArray(VisualParams.STANDARD_PARAM_COUNT) { 128.toByte() }
        val neutralMorph = VisualParams.decode(neutral)
        assertEquals(1.0f, neutralMorph.heightScale, 1e-5f)

        val tall = neutral.copyOf().apply { this[VisualParams.IDX_HEIGHT] = 255.toByte() }
        val short = neutral.copyOf().apply { this[VisualParams.IDX_HEIGHT] = 0.toByte() }
        assertEquals(1.25f, VisualParams.decode(tall).heightScale, 1e-4f)
        assertEquals(0.75f, VisualParams.decode(short).heightScale, 1e-4f)

        val hoverMin = neutral.copyOf().apply { this[VisualParams.IDX_HOVER] = 0.toByte() }
        val hoverMax = neutral.copyOf().apply { this[VisualParams.IDX_HOVER] = 255.toByte() }
        val hoverPlusHalf = neutral.copyOf().apply { this[VisualParams.IDX_HOVER] = 159.toByte() }
        val hoverMinusHalf = neutral.copyOf().apply { this[VisualParams.IDX_HOVER] = 96.toByte() }
        assertEquals(-2.0f, VisualParams.decode(hoverMin).extraHoverZ, 1e-4f)
        assertEquals(2.0f, VisualParams.decode(hoverMax).extraHoverZ, 1e-4f)
        assertEquals(0.5f, VisualParams.decode(hoverPlusHalf).extraHoverZ, 0.01f)
        assertEquals(-0.5f, VisualParams.decode(hoverMinusHalf).extraHoverZ, 0.01f)

        // Short legacy 218-byte payload must decode safely with neutral hover and preserve leading bytes on writeSlider.
        val legacy218 = ByteArray(218) { 128.toByte() }.apply {
            this[VisualParams.IDX_HEIGHT] = 200.toByte()
        }
        val legacyMorph = VisualParams.decode(legacy218)
        assertEquals(0f, legacyMorph.extraHoverZ, 1e-6f)
        assertTrue(legacyMorph.heightScale > 1.0f)

        val hoverSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HOVER }
        assertEquals(hoverSpec.defaultNormalized, VisualParams.readSlider(legacy218, hoverSpec), 1e-6f)
        val extended = VisualParams.writeSlider(legacy218, hoverSpec, 0.625f)
        assertEquals(VisualParams.STANDARD_PARAM_COUNT, extended.size)
        assertEquals(200, extended[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
    }

    @Test
    fun worldPickerHitsClosestOrientedBox() {
        val scene = SceneStore()
        val nearObj = SimObject(
            localId = 10L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(10f, 0f, 0f),
            scale = Vec3(2f, 2f, 2f),
            rotation = Quat.IDENTITY,
        )
        val farObj = SimObject(
            localId = 20L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(25f, 0f, 0f),
            scale = Vec3(2f, 2f, 2f),
            rotation = Quat.IDENTITY,
        )
        scene.putForTest(nearObj)
        scene.putForTest(farObj)

        val ray = WorldPicker.centerRay(eye = Vec3(0f, 0f, 0f), lookAt = Vec3(10f, 0f, 0f))
        val hit = WorldPicker.pick(ray, scene)
        assertNotNull(hit)
        assertEquals(10L, hit!!.obj.localId)
        assertTrue(hit.distance in 8.5f..9.5f)
    }

    @Test
    fun cameraRigModesStereoEyesAndCubemapPoses() {
        val rig = CameraRig()
        val avatarPos = Vec3(128f, 128f, 25f)

        val orbitPose = rig.resolveMono(avatarPos)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertTrue(orbitPose.eye.x < avatarPos.x)

        rig.toggleMouselook()
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        val mlPose = rig.resolveMono(avatarPos)
        assertEquals(avatarPos.z + 1.62f, mlPose.eye.z, 1e-3f)

        val (left, right) = rig.resolveStereoEyes(avatarPos)
        val ipd = sqrt(
            (right.eye.x - left.eye.x) * (right.eye.x - left.eye.x) +
                (right.eye.y - left.eye.y) * (right.eye.y - left.eye.y) +
                (right.eye.z - left.eye.z) * (right.eye.z - left.eye.z),
        )
        assertEquals(rig.stereo.ipdMeters, ipd, 1e-3f)

        val faces = rig.cubemapPoses(avatarPos)
        assertEquals(6, faces.size)
        assertTrue(faces.all { it.fovYDegrees == 90f })

        val bm = CameraBookmark("b1", "Hero", yaw = 1.2f, pitch = 0.5f, distance = 12f, fovDegrees = 45f, mode = CameraMode.ORBIT)
        rig.applyBookmark(bm)
        assertEquals(45f, rig.fovDegrees, 1e-3f)
        assertEquals(12f, rig.distance, 1e-3f)
    }

    @Test
    fun frustumCullerAcceptsVisibleAndRejectsBehindCamera() {
        val rig = CameraRig()
        val pose = rig.resolveMono(Vec3(128f, 128f, 25f))
        val frustum = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.2f, far = 256f)

        assertTrue(frustum.intersectsSphere(Vec3(128f, 128f, 26.6f), 1.5f))
        assertFalse(frustum.intersectsSphere(Vec3(80f, 128f, 25f), 1.0f))
    }

    @Test
    fun dynamicTextureAnimAndFlexibleDeformWork() {
        val anim = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.SMOOTH or TextureAnimParams.LOOP,
            face = -1,
            sizeX = 1,
            sizeY = 1,
            start = 0f,
            length = 1f,
            rate = 0.5f,
        )
        assertTrue(anim.isEnabled)
        assertTrue(anim.appliesToFace(0))
        val base = FaceAppearance(UUID(0L, 0L), floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)
        val shifted = anim.applyTo(base, 0, timeSeconds = 1.0f)
        assertTrue(abs(shifted.offsetU - base.offsetU) > 0.1f)

        val flex = FlexibleParams(softness = 3, gravity = 0.5f, drag = 1.0f, wind = 1.5f, tension = 1.0f, force = Vec3(0.2f, 0f, 0f))
        val face = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, -0.5f, 0f, 0f, 0.5f, 0.1f, 0f, 0.5f),
            normals = floatArrayOf(0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f),
            uvs = floatArrayOf(0f, 0f, 0f, 1f, 1f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val deformed = flex.deformFace(face, timeSeconds = 1.2f)
        assertEquals(0f, deformed.positions[0], 1e-4f)
        assertTrue(abs(deformed.positions[3] - face.positions[3]) > 0.001f || abs(deformed.positions[4] - face.positions[4]) > 0.001f)
        assertFalse("flex deformation must update the lighting normals", face.normals.contentEquals(deformed.normals))
        for (i in 0 until deformed.vertexCount) {
            val x = deformed.normals[i * 3]
            val y = deformed.normals[i * 3 + 1]
            val z = deformed.normals[i * 3 + 2]
            assertEquals(1f, sqrt(x * x + y * y + z * z), 1e-4f)
        }
    }

    @Test
    fun rlvaIsOffByDefaultAndEnforcesWhenOptedIn() {
        val rlva = RlvaEngine()
        assertFalse("RLVa MUST be disabled by default", rlva.enabled)

        val collarId = UUID.randomUUID()
        val ignored = rlva.processCommand(collarId, "Collar", "@sit=n,version=2222")
        assertTrue(ignored.isEmpty())
        assertTrue(rlva.canSit())

        rlva.enabled = true
        val effects = rlva.processCommand(collarId, "Collar", "@sit=n,version=2222")
        assertFalse(rlva.canSit())
        assertTrue(effects.any { it is RlvaEffect.ReplyOnChannel && it.channel == 2222 })

        rlva.processCommand(collarId, "Collar", "@clear")
        assertTrue(rlva.canSit())
    }

    @Test
    fun rlvaOwnerVerificationModesEnforcePolicyAndRejectZeroUuid() {
        val agentId = UUID.randomUUID()
        val trustedOwnerId = UUID.randomUUID()
        val strangerOwnerId = UUID.randomUUID()
        val rlva = RlvaEngine(enabled = true)

        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, rlva.ownerVerificationMode)
        assertTrue(rlva.isAuthorizedOwner(agentId, agentId))
        assertFalse(rlva.isAuthorizedOwner(trustedOwnerId, agentId))
        assertFalse(rlva.isAuthorizedOwner(RlvaEngine.NULL_UUID, agentId))
        assertFalse(rlva.isAuthorizedOwner(RlvaEngine.NULL_UUID, RlvaEngine.NULL_UUID))

        rlva.ownerVerificationMode = RlvaOwnerVerificationMode.TRUSTED_OWNERS
        rlva.setTrustedOwners(setOf(trustedOwnerId, RlvaEngine.NULL_UUID))
        assertFalse("NULL_UUID must never be retained in trustedOwners", RlvaEngine.NULL_UUID in rlva.trustedOwners())
        assertTrue(rlva.isAuthorizedOwner(agentId, agentId))
        assertTrue(rlva.isAuthorizedOwner(trustedOwnerId, agentId))
        assertFalse(rlva.isAuthorizedOwner(strangerOwnerId, agentId))
        assertFalse(rlva.isAuthorizedOwner(RlvaEngine.NULL_UUID, agentId))

        rlva.ownerVerificationMode = RlvaOwnerVerificationMode.ALLOW_ALL
        assertTrue(rlva.isAuthorizedOwner(agentId, agentId))
        assertTrue(rlva.isAuthorizedOwner(trustedOwnerId, agentId))
        assertTrue(rlva.isAuthorizedOwner(strangerOwnerId, agentId))
        assertTrue(rlva.isAuthorizedOwner(RlvaEngine.NULL_UUID, agentId))

        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, RlvaOwnerVerificationMode.fromKey(null))
        assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, RlvaOwnerVerificationMode.fromKey("unknown"))
        assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, RlvaOwnerVerificationMode.fromKey("trusted_owners"))
        assertEquals(RlvaOwnerVerificationMode.ALLOW_ALL, RlvaOwnerVerificationMode.fromKey("ALLOW_ALL"))
    }

    private fun rlvaChatPacket(
        fromName: String,
        objectFullId: UUID,
        ownerId: UUID,
        message: String,
    ): ByteArray = WireWriter()
        .str1(fromName)
        .uuid(objectFullId)
        .uuid(ownerId)
        .u8(2).u8(8).u8(1)
        .vec3(130f, 130f, 30f)
        .str2(message)
        .toByteArray()

    private fun chatRepliesOnChannel(sim: FakeSim, channel: Int): List<String> =
        sim.packets
            .filter { it.first == Msg.ChatFromViewer }
            .mapNotNull { (_, body) ->
                val r = WireReader(body)
                r.uuid(); r.uuid()
                val msg = r.str2()
                r.u8() // type
                val ch = r.s32()
                if (ch == channel) msg else null
            }

    private suspend fun <T> waitUntil(timeoutMs: Long = 5_000L, predicate: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            predicate()?.let { return it }
            delay(20)
        }
        throw AssertionError("condition not met in ${timeoutMs}ms")
    }

    @Test
    fun rlvaOwnerVerificationPoliciesAndKillObjectCleanupOverLoopback() = runBlocking {
        FakeSim("Origin", 1000, 1001).use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
                val session = ViewerSession(http, scope)
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 42,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "",
                    firstName = "Test",
                    lastName = "Resident",
                    regionX = sim.gridX * 256,
                    regionY = sim.gridY * 256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                )
                session.connect(login)
                waitUntil { session.region.value?.takeIf { it.name == "Origin" } }
                session.setRlvaEnabled(true)

                val objectLocalId = 77L
                val objectFullId = UUID.randomUUID()
                val foreignOwnerId = UUID.randomUUID()
                val trustedOwnerId = UUID.randomUUID()

                // Register the object in SceneStore so KillObject can map localId -> fullId.
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        ObjectPackets.full(ObjectSpec(localId = objectLocalId, fullId = objectFullId, position = Vec3(130f, 130f, 30f))),
                        reliable = true,
                    ),
                )
                waitUntil { session.scene.get(objectLocalId) }

                // 1. OWNER_ONLY (default): foreign owner command is ignored (no restriction, no reply on channel 2222).
                val foreignCmd = "@sendchat=n,versionnum=2222"
                sim.inject(Outgoing(Msg.ChatFromSimulator, rlvaChatPacket("Foreign Prim", objectFullId, foreignOwnerId, foreignCmd), reliable = true))
                waitUntil { session.chat.value.firstOrNull { it.text == foreignCmd } }
                delay(80)
                assertTrue("OWNER_ONLY must reject foreign owner @sendchat=n", session.rlva.canSendChat(0))
                assertTrue("OWNER_ONLY must not reply to foreign @versionnum=2222", chatRepliesOnChannel(sim, 2222).isEmpty())
                assertTrue(session.rlvaRestrictions.value.isEmpty())

                // 2. OWNER_ONLY accepts ownerId == agentId and Msg.KillObject releases restrictions + updates StateFlow.
                sim.inject(
                    Outgoing(
                        Msg.ChatFromSimulator,
                        rlvaChatPacket("Owned Prim", objectFullId, sim.agent, "@sendchat=n,setsphere=n,versionnum=2223"),
                        reliable = true,
                    ),
                )
                waitUntil { if (!session.rlva.canSendChat(0)) true else null }
                waitUntil { chatRepliesOnChannel(sim, 2223).firstOrNull() }
                assertTrue(session.rlvaRestrictions.value.any { it.objectId == objectFullId && it.behaviour == "sendchat" })
                assertTrue(session.rlvaVisionSphere.value.active)

                sim.inject(Outgoing(Msg.KillObject, ObjectPackets.kill(listOf(objectLocalId)), reliable = true))
                waitUntil {
                    if (session.rlva.canSendChat(0) &&
                        session.rlvaRestrictions.value.isEmpty() &&
                        !session.rlvaVisionSphere.value.active
                    ) {
                        true
                    } else {
                        null
                    }
                }
                assertTrue("KillObject must update exposed rlvaRestrictions", session.rlvaRestrictions.value.isEmpty())
                assertFalse("KillObject must clear vision sphere state", session.rlvaVisionSphere.value.active)

                // 3. TRUSTED_OWNERS accepts allowlisted foreign owner and rejects unlisted foreign owner.
                session.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.TRUSTED_OWNERS)
                session.setRlvaTrustedOwners(setOf(trustedOwnerId))

                val trustedObjLocalId = 78L
                val trustedObjFullId = UUID.randomUUID()
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        ObjectPackets.full(ObjectSpec(localId = trustedObjLocalId, fullId = trustedObjFullId, position = Vec3(131f, 130f, 30f))),
                        reliable = true,
                    ),
                )
                waitUntil { session.scene.get(trustedObjLocalId) }

                val unlistedCmd = "@fly=n,versionnum=2224"
                sim.inject(Outgoing(Msg.ChatFromSimulator, rlvaChatPacket("Unlisted Prim", trustedObjFullId, foreignOwnerId, unlistedCmd), reliable = true))
                waitUntil { session.chat.value.firstOrNull { it.text == unlistedCmd } }
                delay(80)
                assertTrue("TRUSTED_OWNERS must reject unlisted foreign owner", session.rlva.canFly())
                assertTrue(chatRepliesOnChannel(sim, 2224).isEmpty())

                sim.inject(Outgoing(Msg.ChatFromSimulator, rlvaChatPacket("Trusted Prim", trustedObjFullId, trustedOwnerId, "@fly=n,versionnum=2225"), reliable = true))
                waitUntil { if (!session.rlva.canFly()) true else null }
                waitUntil { chatRepliesOnChannel(sim, 2225).firstOrNull() }

                // KillObject still cleans up in TRUSTED_OWNERS mode.
                sim.inject(Outgoing(Msg.KillObject, ObjectPackets.kill(listOf(trustedObjLocalId)), reliable = true))
                waitUntil { if (session.rlva.canFly() && session.rlvaRestrictions.value.isEmpty()) true else null }
                assertTrue(session.rlvaRestrictions.value.isEmpty())

                // 4. ALLOW_ALL accepts foreign-owned commands, and KillObject still cleans up.
                session.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.ALLOW_ALL)
                val anyObjLocalId = 79L
                val anyObjFullId = UUID.randomUUID()
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        ObjectPackets.full(ObjectSpec(localId = anyObjLocalId, fullId = anyObjFullId, position = Vec3(132f, 130f, 30f))),
                        reliable = true,
                    ),
                )
                waitUntil { session.scene.get(anyObjLocalId) }

                sim.inject(Outgoing(Msg.ChatFromSimulator, rlvaChatPacket("Foreign Play Set", anyObjFullId, foreignOwnerId, "@sit=n,versionnum=2226"), reliable = true))
                waitUntil { if (!session.rlva.canSit()) true else null }
                waitUntil { chatRepliesOnChannel(sim, 2226).firstOrNull() }

                sim.inject(Outgoing(Msg.KillObject, ObjectPackets.kill(listOf(anyObjLocalId)), reliable = true))
                waitUntil { if (session.rlva.canSit() && session.rlvaRestrictions.value.isEmpty()) true else null }
                assertTrue(session.rlvaRestrictions.value.isEmpty())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun regionTransitionClearsNonAttachedRlvaRestrictionsWhilePreservingWornAttachments() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val queues = mapOf(
                    "west" to ConcurrentLinkedQueue<Map<String, Any?>>(),
                    "east" to ConcurrentLinkedQueue<Map<String, Any?>>(),
                )
                val http = FakeHttp { url, _ ->
                    val simName = url.removePrefix("http://caps.test/").substringBefore('/')
                    when {
                        url.endsWith("/seed") -> HttpResponse(200, Llsd.toXml(mapOf("EventQueueGet" to "http://caps.test/$simName/eq")).toByteArray())
                        url.endsWith("/eq") -> {
                            val events = generateSequence { queues[simName]?.poll() }.toList()
                            if (events.isEmpty()) {
                                Thread.sleep(30)
                                HttpResponse(499, ByteArray(0))
                            } else {
                                HttpResponse(200, Llsd.toXml(mapOf("id" to 1, "events" to events)).toByteArray())
                            }
                        }
                        else -> HttpResponse(404, ByteArray(0))
                    }
                }
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    val session = ViewerSession(http, scope)
                    val login = LoginResult(
                        agentId = west.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = "",
                        circuitCode = 88,
                        simIp = "127.0.0.1",
                        simPort = west.socket.localPort,
                        seedCapability = "http://caps.test/west/seed",
                        firstName = "Test",
                        lastName = "Resident",
                        regionX = west.gridX * 256,
                        regionY = west.gridY * 256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = null,
                        mfaHash = null,
                        raw = emptyMap(),
                    )
                    session.connect(login)
                    waitUntil { session.region.value?.takeIf { it.name == "West" } }
                    session.setRlvaEnabled(true)

                    val rezzedFullId = UUID.randomUUID()
                    val wornCollarFullId = UUID.randomUUID()
                    session.scene.putForTest(
                        SimObject(
                            localId = 101L,
                            fullId = rezzedFullId,
                            attachmentPoint = 0,
                            pcode = PCode.PRIM,
                        ),
                    )
                    session.scene.putForTest(
                        SimObject(
                            localId = 102L,
                            fullId = wornCollarFullId,
                            attachmentPoint = 1, // chest attachment
                            pcode = PCode.PRIM,
                        ),
                    )

                    // Issue one restriction from the rezzed world object and one from the worn attachment.
                    west.inject(Outgoing(Msg.ChatFromSimulator, rlvaChatPacket("Rezzed Cage", rezzedFullId, west.agent, "@sendchat=n"), reliable = true))
                    west.inject(Outgoing(Msg.ChatFromSimulator, rlvaChatPacket("Worn Collar", wornCollarFullId, west.agent, "@fly=n"), reliable = true))
                    waitUntil {
                        if (!session.rlva.canSendChat(0) &&
                            !session.rlva.canFly() &&
                            session.rlvaRestrictions.value.size == 2
                        ) {
                            true
                        } else {
                            null
                        }
                    }
                    assertEquals(2, session.rlvaRestrictions.value.size)

                    // Cross into East region -> enterSimulator clears non-attached objects while keeping worn attachments.
                    queues.getValue("west").add(
                        mapOf(
                            "message" to "CrossedRegion",
                            "body" to mapOf(
                                "RegionData" to listOf(
                                    mapOf(
                                        "SimIP" to byteArrayOf(127, 0, 0, 1),
                                        "SimPort" to east.socket.localPort,
                                        "SeedCapability" to "http://caps.test/east/seed",
                                    ),
                                ),
                            ),
                        ),
                    )
                    waitUntil { session.region.value?.takeIf { it.name == "East" } }

                    assertTrue("Rezzed object @sendchat=n must clear on region crossing", session.rlva.canSendChat(0))
                    assertFalse("Worn attachment @fly=n must persist across region crossing", session.rlva.canFly())
                    assertEquals(1, session.rlvaRestrictions.value.size)
                    assertEquals(wornCollarFullId, session.rlvaRestrictions.value.single().objectId)

                    session.logout()
                } finally {
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun avatarComplexityAndJellyDollEvaluation() {
        val avId = UUID.randomUUID()
        val avatar = SimObject(localId = 1L, fullId = avId, pcode = PCode.AVATAR)
        val heavyMeshAttachments = (1..25).map { idx ->
            SimObject(
                localId = 100L + idx,
                parentId = 1L,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5), // 5 = MESH
            )
        }

        val capped = AvatarComplexity.evaluate(avatar, heavyMeshAttachments, maxComplexity = 50_000)
        assertTrue(capped.score > 50_000)
        assertTrue(capped.isJellyDoll)

        val selfExempt = AvatarComplexity.evaluate(avatar, heavyMeshAttachments, maxComplexity = 50_000, isSelf = true)
        assertFalse("Own avatar must never become a JellyDoll", selfExempt.isJellyDoll)

        val overridden = AvatarComplexity.evaluate(
            avatar,
            heavyMeshAttachments,
            maxComplexity = 50_000,
            override = AvatarRenderOverride.ALWAYS_RENDER,
        )
        assertFalse(overridden.isJellyDoll)
    }

    @Test
    fun areaSearchFiltersByTextScriptedAndDistance() {
        val scene = SceneStore()
        val lamp = SimObject(
            localId = 50L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(132f, 128f, 25f),
            text = "Magic Lamp",
            updateFlags = 0x00000004L, // scripted
            light = LightParams.DEFAULT,
        )
        val rock = SimObject(
            localId = 51L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(160f, 128f, 25f),
            text = "Plain Rock",
        )
        scene.putForTest(lamp)
        scene.putForTest(rock)

        val hits = AreaSearchEngine.search(
            scene = scene,
            referencePos = Vec3(128f, 128f, 25f),
            query = AreaSearchQuery(text = "magic", onlyScripted = true, onlyLights = true),
        )
        assertEquals(1, hits.size)
        assertEquals(50L, hits[0].localId)
    }

    @Test
    fun equirectangularStitcherAndGpanoXmpInjection() {
        val faceSize = 8
        val solidFaces = List(6) { idx ->
            ByteArray(faceSize * faceSize * 4) { i ->
                when (i % 4) {
                    0 -> (40 * idx).toByte()
                    1 -> 120.toByte()
                    2 -> 200.toByte()
                    else -> 255.toByte()
                }
            }
        }
        val stitched = EquirectangularStitcher.stitch(solidFaces, faceSize, outWidth = 32, outHeight = 16)
        assertEquals(32 * 16 * 4, stitched.size)

        val xmp = EquirectangularStitcher.buildGpanoXmp(2048, 1024)
        assertTrue(xmp.contains("GPano:ProjectionType>equirectangular"))

        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val injected = EquirectangularStitcher.injectXmpIntoJpeg(fakeJpeg, xmp)
        assertTrue(injected.size > fakeJpeg.size)
        assertEquals(0xFF.toByte(), injected[0])
        assertEquals(0xD8.toByte(), injected[1])
        assertEquals(0xFF.toByte(), injected[2])
        assertEquals(0xE1.toByte(), injected[3])
    }
}
