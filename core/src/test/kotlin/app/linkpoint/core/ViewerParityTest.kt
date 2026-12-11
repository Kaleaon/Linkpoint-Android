package app.linkpoint.core

import app.linkpoint.core.image.EquirectangularStitcher
import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.AnimationPlayer
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.AvatarRig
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
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt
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
        assertEquals(254, VisualParams.STANDARD_PARAM_COUNT)
        assertEquals(254, VisualParams.TRANSMITTED_PARAM_IDS.size)

        // Verify exact avatar_lad.xml wire indices for all curated body shape sliders.
        val expectedWireIndices = mapOf(
            33 to 25,   // Height
            34 to 26,   // Body Thickness
            36 to 28,   // Shoulders
            37 to 29,   // Hip Width
            38 to 30,   // Torso Length
            105 to 35,  // Breast Size
            157 to 60,  // Belly Size
            515 to 85,  // Foot Size
            637 to 101, // Body Fat
            675 to 118, // Hand Size
            682 to 121, // Head Size
            683 to 122, // Neck Thickness
            692 to 126, // Leg Length
            693 to 127, // Arm Length
            756 to 149, // Neck Length
            795 to 166, // Butt Size
            842 to 202, // Waist Height / Hip Length
        )
        assertEquals(expectedWireIndices.size, VisualParams.EDITABLE_SLIDERS.size)
        for (spec in VisualParams.EDITABLE_SLIDERS) {
            val expected = expectedWireIndices[spec.id]
            assertNotNull("Unexpected slider id ${spec.id}", expected)
            assertEquals("Wire index mismatch for ${spec.label} (id ${spec.id})", expected!!, spec.paramIndex)
            assertEquals(expected, VisualParams.wireIndexForParamId(spec.id))
            assertFalse("Hover Height must not be in VisualParams.EDITABLE_SLIDERS", spec.label.contains("Hover", ignoreCase = true))
        }
        assertEquals(25, VisualParams.IDX_HEIGHT)
        assertEquals(101, VisualParams.IDX_BODY_FAT)
        assertEquals(126, VisualParams.IDX_LEG_LENGTH)
        assertEquals(202, VisualParams.IDX_WAIST_HEIGHT)

        val base = VisualParams.defaultParams()
        assertEquals(254, base.size)
        val breastSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_BREAST_SIZE }
        val updated = VisualParams.writeSlider(base, breastSpec, 0.95f)
        assertEquals(0.95f, VisualParams.readSlider(updated, breastSpec), 0.02f)

        val morph = VisualParams.decode(updated)
        val pecScale = morph.scaleFor("LEFT_PEC")
        assertTrue("Increasing chest slider should expand LEFT_PEC collision volume", pecScale.x > 1.25f)

        // Height (wire 25) and Waist Height (wire 202) should affect local skeletal proportions.
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val tallMorph = VisualParams.decode(VisualParams.writeSlider(base, heightSpec, 1.0f))
        val shortMorph = VisualParams.decode(VisualParams.writeSlider(base, heightSpec, 0.0f))
        assertTrue("Tall height should elongate mChest Z offset", tallMorph.offsetFor("mChest").z > shortMorph.offsetFor("mChest").z)
        assertTrue("Tall height should lengthen leg offset downward", tallMorph.offsetFor("mKneeLeft").z < shortMorph.offsetFor("mKneeLeft").z)

        val waistSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_WAIST_HEIGHT }
        val highWaistMorph = VisualParams.decode(VisualParams.writeSlider(base, waistSpec, 1.0f))
        val lowWaistMorph = VisualParams.decode(VisualParams.writeSlider(base, waistSpec, 0.0f))
        assertTrue("Higher waist should raise mTorso Z offset", highWaistMorph.offsetFor("mTorso").z > lowWaistMorph.offsetFor("mTorso").z)
        assertTrue("Higher waist should increase PELVIS Z scale", highWaistMorph.scaleFor("PELVIS").z > lowWaistMorph.scaleFor("PELVIS").z)

        // Byte 50 is Hair Sides (id 134) and must NEVER alter pelvis height in AvatarRig.computePose.
        val hairSidesLow = base.copyOf().also { it[50] = 0.toByte() }
        val hairSidesHigh = base.copyOf().also { it[50] = 255.toByte() }
        val poseLow = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0.12f, shapeMorph = VisualParams.decode(hairSidesLow))
        val poseHigh = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0.12f, shapeMorph = VisualParams.decode(hairSidesHigh))
        val poseNoMorph = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0.12f, shapeMorph = null)
        assertEquals(poseNoMorph.pelvisZ, poseLow.pelvisZ, 1e-5f)
        assertEquals(poseNoMorph.pelvisZ, poseHigh.pelvisZ, 1e-5f)
        assertEquals(poseNoMorph.jointPosition("mPelvis").z, poseHigh.jointPosition("mPelvis").z, 1e-5f)

        // Pelvis Z must respond solely to avatarScaleZ and hoverZ.
        val poseRaisedHover = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0.37f, shapeMorph = VisualParams.decode(hairSidesHigh))
        assertEquals(0.25f, poseRaisedHover.pelvisZ - poseHigh.pelvisZ, 1e-5f)
    }

    @Test
    fun visualParamsShortLegacyPayloadPreservesBytesOnWriteSlider() {
        val legacy218 = ByteArray(218) { 128.toByte() }.apply {
            this[VisualParams.IDX_HEIGHT] = 200.toByte()
        }
        val legacyMorph = VisualParams.decode(legacy218)
        assertTrue(legacyMorph.offsetFor("mChest").z > 0f)

        val waistSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_WAIST_HEIGHT }
        val extended = VisualParams.writeSlider(legacy218, waistSpec, 0.75f)
        assertEquals(VisualParams.STANDARD_PARAM_COUNT, extended.size)
        assertEquals(200, extended[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
        assertEquals(0.75f, VisualParams.readSlider(extended, waistSpec), 0.02f)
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
