package app.linkpoint.core

import app.linkpoint.core.image.EquirectangularStitcher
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
        val base = VisualParams.defaultParams()
        assertEquals(249, VisualParams.STANDARD_PARAM_COUNT)
        assertEquals(249, base.size)
        assertEquals(83, VisualParams.EDITABLE_SLIDERS.size)
        assertEquals(
            listOf("Body", "Torso", "Legs", "Head", "Eyes", "Ears", "Nose", "Mouth", "Chin"),
            VisualParams.SHAPE_CATEGORIES,
        )

        // Verify exact ID-sorted group="0" wire indices from avatar_lad.xml.
        val expectedIndices = mapOf(
            33 to VisualParams.IDX_HEIGHT,
            34 to VisualParams.IDX_BODY_THICKNESS,
            36 to VisualParams.IDX_SHOULDER_WIDTH,
            37 to VisualParams.IDX_HIP_WIDTH,
            38 to VisualParams.IDX_TORSO_LENGTH,
            80 to VisualParams.IDX_MALE,
            105 to VisualParams.IDX_BREAST_SIZE,
            157 to VisualParams.IDX_BELLY_SIZE,
            507 to VisualParams.IDX_BREAST_BUOYANCY,
            515 to VisualParams.IDX_FOOT_SIZE,
            637 to VisualParams.IDX_BODY_FAT,
            675 to VisualParams.IDX_HAND_SIZE,
            676 to VisualParams.IDX_LOVE_HANDLES,
            682 to VisualParams.IDX_HEAD_SIZE,
            683 to VisualParams.IDX_NECK_THICKNESS,
            684 to VisualParams.IDX_BREAST_CLEAVAGE,
            685 to VisualParams.IDX_PECTORALS,
            692 to VisualParams.IDX_LEG_LENGTH,
            693 to VisualParams.IDX_ARM_LENGTH,
            753 to VisualParams.IDX_SADDLEBAGS,
            756 to VisualParams.IDX_NECK_LENGTH,
            795 to VisualParams.IDX_BUTT_SIZE,
            841 to VisualParams.IDX_KNEE_ANGLE,
            842 to VisualParams.IDX_HIP_LENGTH,
            879 to VisualParams.IDX_PACKAGE,
            11001 to VisualParams.IDX_HOVER,
        )
        val byId = VisualParams.EDITABLE_SLIDERS.associateBy { it.id }
        for ((paramId, wireIdx) in expectedIndices) {
            val spec = byId[paramId]
            assertNotNull("Missing slider spec for avatar_lad param id=$paramId", spec)
            assertEquals("Wire index mismatch for param id=$paramId", wireIdx, spec!!.paramIndex)
        }

        // Round-trip writeSlider/readSlider across all 83 sliders.
        for (spec in VisualParams.EDITABLE_SLIDERS) {
            val written = VisualParams.writeSlider(base, spec, 0.80f)
            assertEquals(VisualParams.STANDARD_PARAM_COUNT, written.size)
            assertEquals("Round-trip mismatch for ${spec.label} (id=${spec.id})", 0.80f, VisualParams.readSlider(written, spec), 0.01f)
        }

        // Verify breast slider expands LEFT_PEC collision volume.
        val breastSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_BREAST_SIZE }
        val updated = VisualParams.writeSlider(base, breastSpec, 0.95f)
        assertEquals(0.95f, VisualParams.readSlider(updated, breastSpec), 0.02f)

        val morph = VisualParams.decode(updated)
        val pecScale = morph.scaleFor("LEFT_PEC")
        assertTrue("Increasing chest slider should expand LEFT_PEC collision volume (got $pecScale)", pecScale.x > 1.25f)

        // Verify decode handles arbitrary payload lengths safely (0, truncated, 218, 249).
        assertEquals(app.linkpoint.core.scene.AvatarShapeMorph.IDENTITY, VisualParams.decode(ByteArray(0)))
        assertNotNull(VisualParams.decode(ByteArray(10) { 128.toByte() }))
        assertNotNull(VisualParams.decode(ByteArray(218) { 128.toByte() }))
        assertNotNull(VisualParams.decode(ByteArray(249) { 128.toByte() }))
    }

    @Test
    fun bentoFacialSlidersDriveMFaceBonesAndRigContainsAll46FacialJoints() {
        val mFaceJointsInRig = app.linkpoint.core.scene.AvatarRig.JOINT_INDEX.keys.filter { it.startsWith("mFace") }
        assertEquals("AvatarRig must contain all 46 Bento mFace* joints", 46, mFaceJointsInRig.size)
        assertTrue("mFaceEyecornerInnerLeft" in app.linkpoint.core.scene.AvatarRig.JOINT_INDEX)
        assertTrue("mFaceEyecornerInnerRight" in app.linkpoint.core.scene.AvatarRig.JOINT_INDEX)

        val base = VisualParams.defaultParams()
        val baseMorph = VisualParams.decode(base)
        val byLabel = VisualParams.EDITABLE_SLIDERS.associateBy { it.label }

        val facialChecks = listOf(
            "Nose Size" to "mFaceNoseCenter",
            "Jaw Angle" to "mFaceJawShaper",
            "Eye Spacing" to "mFaceEyeLidUpperLeft",
            "Lip Width" to "mFaceLipCornerLeft",
            "Head Size" to "mHead",
        )
        for ((sliderLabel, expectedBone) in facialChecks) {
            val spec = byLabel[sliderLabel]
            assertNotNull("Missing slider '$sliderLabel'", spec)
            val morphed = VisualParams.decode(VisualParams.writeSlider(base, spec!!, 1.0f))
            val scaleChanged = morphed.scaleFor(expectedBone) != baseMorph.scaleFor(expectedBone)
            val offsetChanged = morphed.offsetFor(expectedBone) != baseMorph.offsetFor(expectedBone)
            assertTrue(
                "Slider '$sliderLabel' should modify bone '$expectedBone' (scale=${morphed.scaleFor(expectedBone)}, offset=${morphed.offsetFor(expectedBone)})",
                scaleChanged || offsetChanged,
            )
        }
    }

    @Test
    fun classicAvatarBodyMeshDeformsWithBodyVolumeAndFacialSliders() {
        val base = VisualParams.defaultParams()
        val basePose = app.linkpoint.core.scene.AvatarRig.computePose(1.8f, shapeMorph = VisualParams.decode(base))
        val baseFaces = app.linkpoint.core.scene.AvatarBodyMesh.skinFor(basePose)

        fun maxDelta(a: FloatArray, b: FloatArray): Float {
            var m = 0f
            for (i in a.indices) {
                val d = kotlin.math.abs(a[i] - b[i])
                if (d > m) m = d
            }
            return m
        }

        // Body-volume sliders deform FACE_UPPER and FACE_LOWER.
        val upperSliders = listOf("Breast Size", "Belly Size", "Love Handles", "Body Fat")
        for (label in upperSliders) {
            val spec = VisualParams.EDITABLE_SLIDERS.first { it.label == label }
            val morphedPose = app.linkpoint.core.scene.AvatarRig.computePose(
                1.8f,
                shapeMorph = VisualParams.decode(VisualParams.writeSlider(base, spec, 1.0f)),
            )
            val skinned = app.linkpoint.core.scene.AvatarBodyMesh.skinFor(morphedPose)
            val upperDiff = maxDelta(
                baseFaces[app.linkpoint.core.scene.AvatarBodyMesh.FACE_UPPER].positions,
                skinned[app.linkpoint.core.scene.AvatarBodyMesh.FACE_UPPER].positions,
            )
            assertTrue("Slider '$label' must visibly deform FACE_UPPER (maxDelta=$upperDiff)", upperDiff > 0.002f)
        }

        val lowerSliders = listOf("Butt Size", "Body Fat")
        for (label in lowerSliders) {
            val spec = VisualParams.EDITABLE_SLIDERS.first { it.label == label }
            val morphedPose = app.linkpoint.core.scene.AvatarRig.computePose(
                1.8f,
                shapeMorph = VisualParams.decode(VisualParams.writeSlider(base, spec, 1.0f)),
            )
            val skinned = app.linkpoint.core.scene.AvatarBodyMesh.skinFor(morphedPose)
            val lowerDiff = maxDelta(
                baseFaces[app.linkpoint.core.scene.AvatarBodyMesh.FACE_LOWER].positions,
                skinned[app.linkpoint.core.scene.AvatarBodyMesh.FACE_LOWER].positions,
            )
            assertTrue("Slider '$label' must visibly deform FACE_LOWER (maxDelta=$lowerDiff)", lowerDiff > 0.002f)
        }

        // Facial sliders deform front vertices of FACE_HEAD.
        val noseSpec = VisualParams.EDITABLE_SLIDERS.first { it.label == "Nose Size" }
        val nosePose = app.linkpoint.core.scene.AvatarRig.computePose(
            1.8f,
            shapeMorph = VisualParams.decode(VisualParams.writeSlider(base, noseSpec, 1.0f)),
        )
        val noseFaces = app.linkpoint.core.scene.AvatarBodyMesh.skinFor(nosePose)
        val headDiff = maxDelta(
            baseFaces[app.linkpoint.core.scene.AvatarBodyMesh.FACE_HEAD].positions,
            noseFaces[app.linkpoint.core.scene.AvatarBodyMesh.FACE_HEAD].positions,
        )
        assertTrue("Slider 'Nose Size' must deform FACE_HEAD front vertices (maxDelta=$headDiff)", headDiff > 0.001f)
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
