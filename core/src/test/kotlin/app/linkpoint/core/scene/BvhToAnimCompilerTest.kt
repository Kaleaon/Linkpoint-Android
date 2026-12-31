package app.linkpoint.core.scene

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BvhToAnimCompilerTest {
    private val sampleBvh =
        """
        HIERARCHY
        ROOT hip
        {
          OFFSET 0.0 0.0 0.0
          CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
          JOINT chest
          {
            OFFSET 0.0 10.0 0.0
            CHANNELS 3 Zrotation Xrotation Yrotation
            JOINT rShldr
            {
              OFFSET -5.0 2.0 0.0
              CHANNELS 3 Zrotation Xrotation Yrotation
              End Site
              {
                OFFSET -10.0 0.0 0.0
              }
            }
          }
        }
        MOTION
        Frames: 3
        Frame Time: 0.5
        0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0
        10.0 5.0 0.0 0.0 0.0 90.0 0.0 30.0 0.0 45.0 0.0 0.0
        20.0 10.0 0.0 0.0 0.0 180.0 0.0 60.0 0.0 90.0 0.0 0.0
        """.trimIndent().toByteArray(Charsets.UTF_8)

    @Test
    fun compilesBvhToValidSlAnimAndRoundTripsThroughAnimDecoder() {
        assertTrue(BvhToAnimCompiler.isBvh(sampleBvh))

        val compiled =
            BvhToAnimCompiler.compile(
                sampleBvh,
                BvhCompileOptions(basePriority = 4, loop = true, easeInDuration = 0.2f, easeOutDuration = 0.4f),
            )
        assertFalse(BvhToAnimCompiler.isBvh(compiled))

        val decoded = AnimDecoder.decode(compiled)
        assertEquals(1, decoded.version)
        assertEquals(0, decoded.subVersion)
        assertEquals(4, decoded.basePriority)
        // Frame 0 is stripped as the SL reference pose; 2 emitted frames at 0.5s => 0.5s duration.
        assertEquals(0.5f, decoded.duration, 1e-4f)
        assertTrue(decoded.loop)
        assertEquals(0.2f, decoded.easeInDuration, 1e-4f)
        assertEquals(0.4f, decoded.easeOutDuration, 1e-4f)
        assertEquals(listOf("mPelvis", "mChest", "mShoulderRight"), decoded.joints.map { it.name })

        val pelvis = decoded.joints[0]
        assertEquals(2, pelvis.rotations.size)
        assertEquals(2, pelvis.positions.size)
        // Emitted key 0 is BVH frame 1 (t=0): delta (x=10in->y_sl=0.254m, y=5in->z_sl=0.127m)
        // Emitted key 1 is BVH frame 2 (t=0.5): delta (x=20in->y_sl=0.508m, y=10in->z_sl=0.254m)
        assertEquals(0f, pelvis.positions[0].time, 1e-3f)
        assertEquals(0.254f, pelvis.positions[0].position.y, 1e-3f)
        assertEquals(0.127f, pelvis.positions[0].position.z, 1e-3f)
        assertEquals(0.5f, pelvis.positions[1].time, 1e-3f)
        assertEquals(0.508f, pelvis.positions[1].position.y, 1e-3f)
        assertEquals(0.254f, pelvis.positions[1].position.z, 1e-3f)
        // Emitted key 0 (BVH frame 1): Yrotation=90 deg around BVH Y -> SL Z axis -> qz ~= sin(45 deg) = 0.7071
        assertEquals(0f, pelvis.rotations[0].time, 1e-3f)
        assertEquals(0.7071f, pelvis.rotations[0].rotation.z, 1e-2f)
    }

    @Test
    fun prepareForUploadPassesValidAnimThroughAndRejectsGarbage() {
        val validAnim = BvhToAnimCompiler.compile(sampleBvh)
        val passthrough = BvhToAnimCompiler.prepareForUpload(validAnim)
        assertArrayEquals(validAnim, passthrough)

        assertThrows(IllegalArgumentException::class.java) {
            BvhToAnimCompiler.prepareForUpload("not a bvh or anim".toByteArray(Charsets.UTF_8))
        }
    }

    @Test
    fun prepareForUploadPassesLegacyV01AnimThroughUnchanged() {
        val legacyV01 = AnimDecoderTest.buildLegacyV01Anim(
            version = 0,
            subVersion = 1,
            duration = 2.0f,
            joints = listOf(
                AnimDecoderTest.RawV01Joint(
                    name = "mPelvis",
                    priority = 3,
                    rotKeys = listOf(
                        AnimDecoderTest.RawV01Key(0f, 0f, 0f, 0f),
                        AnimDecoderTest.RawV01Key(2.0f, 0f, 0f, 0.70710677f),
                    ),
                    posKeys = listOf(
                        AnimDecoderTest.RawV01Key(0f, 0f, 0f, 0f),
                        AnimDecoderTest.RawV01Key(2.0f, 0.1f, 0.2f, 0.3f),
                    ),
                ),
            ),
        )
        val passthrough = BvhToAnimCompiler.prepareForUpload(legacyV01)
        assertArrayEquals(legacyV01, passthrough)

        val tooLongLegacyV01 = AnimDecoderTest.buildLegacyV01Anim(
            version = 0,
            subVersion = 1,
            duration = 65.0f,
        )
        assertThrows(IllegalArgumentException::class.java) {
            BvhToAnimCompiler.prepareForUpload(tooLongLegacyV01)
        }
    }

    @Test
    fun rejectsBvhExceedingSecondLifeDurationLimit() {
        val tooLongBvh =
            """
            HIERARCHY
            ROOT mPelvis
            {
              OFFSET 0 0 0
              CHANNELS 3 Zrotation Xrotation Yrotation
            }
            MOTION
            Frames: 2
            Frame Time: 65.0
            0 0 0
            0 0 0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        assertThrows(IllegalArgumentException::class.java) {
            BvhToAnimCompiler.compile(tooLongBvh)
        }
    }

    @Test
    fun poserBvhUsesSlBasisSubtractsFrameZeroHipHeightAndStripsUnmovedJoints() {
        val poserBvh =
            """
            HIERARCHY
            ROOT hips
            {
              OFFSET 0.0 40.0 0.0
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
              JOINT waist
              {
                OFFSET 0.0 5.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                JOINT spine1
                {
                  OFFSET 0.0 5.0 0.0
                  CHANNELS 3 Zrotation Xrotation Yrotation
                  End Site
                  {
                    OFFSET 0.0 5.0 0.0
                  }
                }
              }
              JOINT lThigh
              {
                OFFSET 4.0 -2.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 -18.0 0.0
                }
              }
              JOINT rThigh
              {
                OFFSET -4.0 -2.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 -18.0 0.0
                }
              }
            }
            MOTION
            Frames: 3
            Frame Time: 0.25
            0.0 40.0 0.0  0.0 0.0 0.0   0.0 0.0 0.0   0.0 0.0 0.0   0.0 0.0 0.0   15.0 0.0 0.0
            0.0 42.0 4.0  0.0 0.0 90.0  0.0 90.0 0.0  90.0 0.0 0.0  0.0 0.0 0.0   15.0 0.0 0.0
            0.0 40.0 0.0  0.0 0.0 0.0   0.0 0.0 0.0   0.0 0.0 0.0   0.0 0.0 0.0   15.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        val compiled = BvhToAnimCompiler.compileWithMetadata(poserBvh)
        assertEquals(2, compiled.frameCount)

        val decoded = AnimDecoder.decode(AnimDecoder.encode(compiled.anim))
        assertEquals(0.25f, decoded.duration, 1e-4f)
        assertEquals(listOf("mPelvis", "mTorso", "mChest"), decoded.joints.map { it.name })

        // Frame 0 is stripped; emitted key 0 is BVH frame 1 with delta relative to Frame 0's 40-inch hip height:
        // z_bvh=+4in -> x_sl=+0.1016m, y_bvh=+2in -> z_sl=+0.0508m.
        val pelvis = decoded.joints[0]
        assertEquals(2, pelvis.positions.size)
        assertEquals(2, pelvis.rotations.size)
        assertEquals(0f, pelvis.positions[0].time, 1e-3f)
        assertEquals(4f * 0.0254f, pelvis.positions[0].position.x, 1e-3f)
        assertEquals(0f, pelvis.positions[0].position.y, 1e-3f)
        assertEquals(2f * 0.0254f, pelvis.positions[0].position.z, 1e-3f)
        // Emitted key 1 (BVH frame 2) returns to Frame 0's 40-inch hip height -> zero delta.
        assertEquals(0.25f, pelvis.positions[1].time, 1e-3f)
        assertEquals(0f, pelvis.positions[1].position.x, 1e-3f)
        assertEquals(0f, pelvis.positions[1].position.y, 1e-3f)
        assertEquals(0f, pelvis.positions[1].position.z, 1e-3f)
        // Yaw (Yrotation=90 deg in BVH) maps to SL Z axis.
        assertEquals(0f, pelvis.rotations[0].rotation.x, 1e-2f)
        assertEquals(0f, pelvis.rotations[0].rotation.y, 1e-2f)
        assertEquals(0.7071f, pelvis.rotations[0].rotation.z, 1e-2f)

        // Pitch (Xrotation=90 deg in BVH) maps to SL Y axis.
        val torso = decoded.joints[1]
        assertEquals(0f, torso.rotations[0].rotation.x, 1e-2f)
        assertEquals(0.7071f, torso.rotations[0].rotation.y, 1e-2f)
        assertEquals(0f, torso.rotations[0].rotation.z, 1e-2f)

        // Roll (Zrotation=90 deg in BVH) maps to SL X axis.
        val chest = decoded.joints[2]
        assertEquals(0.7071f, chest.rotations[0].rotation.x, 1e-2f)
        assertEquals(0f, chest.rotations[0].rotation.y, 1e-2f)
        assertEquals(0f, chest.rotations[0].rotation.z, 1e-2f)
    }

    @Test
    fun omitsAllZeroRootPositionTrackAndUnmovedRootWhenOnlyLimbMoves() {
        val waveBvh =
            """
            HIERARCHY
            ROOT hips
            {
              OFFSET 0.0 40.0 0.0
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
              JOINT rShldr
              {
                OFFSET -5.0 10.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET -10.0 0.0 0.0
                }
              }
            }
            MOTION
            Frames: 3
            Frame Time: 0.25
            0.0 40.0 0.0  0.0 0.0 0.0  0.0 0.0 0.0
            0.0 40.0 0.0  0.0 0.0 0.0  0.0 45.0 0.0
            0.0 40.0 0.0  0.0 0.0 0.0  0.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        val decoded = AnimDecoder.decode(BvhToAnimCompiler.compile(waveBvh))
        assertEquals(listOf("mShoulderRight"), decoded.joints.map { it.name })
    }

    @Test
    fun singleFramePoseKeepsNonIdentityRotationsAndFullyStaticBvhRetainsRoot() {
        val singleFramePose =
            """
            HIERARCHY
            ROOT hips
            {
              OFFSET 0.0 40.0 0.0
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
              JOINT spine
              {
                OFFSET 0.0 5.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 5.0 0.0
                }
              }
              JOINT lThigh
              {
                OFFSET 4.0 -2.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 -18.0 0.0
                }
              }
            }
            MOTION
            Frames: 1
            Frame Time: 0.1
            0.0 40.0 0.0  0.0 0.0 0.0  0.0 90.0 0.0  0.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        val poseDecoded = AnimDecoder.decode(BvhToAnimCompiler.compile(singleFramePose))
        assertEquals(listOf("mTorso"), poseDecoded.joints.map { it.name })
        assertEquals(0.7071f, poseDecoded.joints[0].rotations[0].rotation.y, 1e-2f)

        val fullyStaticBvh =
            """
            HIERARCHY
            ROOT hips
            {
              OFFSET 0.0 40.0 0.0
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
              JOINT lThigh
              {
                OFFSET 4.0 -2.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 -18.0 0.0
                }
              }
            }
            MOTION
            Frames: 2
            Frame Time: 0.5
            0.0 40.0 0.0  0.0 0.0 0.0  0.0 0.0 0.0
            0.0 40.0 0.0  0.0 0.0 0.0  0.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        val staticDecoded = AnimDecoder.decode(BvhToAnimCompiler.compile(fullyStaticBvh))
        assertEquals(0.5f, staticDecoded.duration, 1e-4f)
        assertEquals(listOf("mPelvis"), staticDecoded.joints.map { it.name })
        assertEquals(1, staticDecoded.joints[0].rotations.size)
        assertEquals(0f, staticDecoded.joints[0].rotations[0].time, 1e-3f)
        assertEquals(0, staticDecoded.joints[0].positions.size)
    }

    @Test
    fun twoFrameStaticPoseStripsReferenceFrameAndEmitsSingleHeldKeyframeAtZero() {
        val twoFramePose =
            """
            HIERARCHY
            ROOT hips
            {
              OFFSET 0.0 40.0 0.0
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
              JOINT waist
              {
                OFFSET 0.0 5.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 5.0 0.0
                }
              }
              JOINT rThigh
              {
                OFFSET -4.0 -2.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 -18.0 0.0
                }
              }
            }
            MOTION
            Frames: 2
            Frame Time: 0.25
            0.0 40.0 0.0  0.0 0.0 0.0   0.0 0.0 0.0   15.0 0.0 0.0
            0.0 42.0 0.0  0.0 0.0 0.0   0.0 90.0 0.0  15.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        val compiled = BvhToAnimCompiler.compileWithMetadata(twoFramePose)
        assertEquals(1, compiled.frameCount)

        val decoded = AnimDecoder.decode(AnimDecoder.encode(compiled.anim))
        assertEquals(0.25f, decoded.duration, 1e-4f)
        assertEquals(listOf("mPelvis", "mTorso"), decoded.joints.map { it.name })

        val pelvis = decoded.joints[0]
        assertEquals(0, pelvis.rotations.size)
        assertEquals(1, pelvis.positions.size)
        assertEquals(0f, pelvis.positions[0].time, 1e-3f)
        assertEquals(2f * 0.0254f, pelvis.positions[0].position.z, 1e-3f)

        val torso = decoded.joints[1]
        assertEquals(1, torso.rotations.size)
        assertEquals(0f, torso.rotations[0].time, 1e-3f)
        assertEquals(0.7071f, torso.rotations[0].rotation.y, 1e-2f)
    }

    @Test
    fun singleFramePosePreservesLoweredPelvisHeightRelativeToOffset() {
        val sitPose =
            """
            HIERARCHY
            ROOT hips
            {
              OFFSET 0.0 40.0 0.0
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
              JOINT spine
              {
                OFFSET 0.0 5.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 5.0 0.0
                }
              }
            }
            MOTION
            Frames: 1
            Frame Time: 0.1
            0.0 24.0 4.0  0.0 0.0 0.0  0.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        val compiled = BvhToAnimCompiler.compileWithMetadata(sitPose)
        assertEquals(1, compiled.frameCount)

        val decoded = AnimDecoder.decode(AnimDecoder.encode(compiled.anim))
        assertEquals(listOf("mPelvis"), decoded.joints.map { it.name })

        val pelvis = decoded.joints[0]
        assertEquals(0, pelvis.rotations.size)
        assertEquals(1, pelvis.positions.size)
        assertEquals(0f, pelvis.positions[0].time, 1e-3f)
        // deltaBvh = (0, -16, +4) in -> SL (x=+4in, y=0, z=-16in)
        assertEquals(4f * 0.0254f, pelvis.positions[0].position.x, 1e-3f)
        assertEquals(0f, pelvis.positions[0].position.y, 1e-3f)
        assertEquals(-16f * 0.0254f, pelvis.positions[0].position.z, 1e-3f)
    }

    @Test
    fun singleFrameZeroOffsetRelativeBvhPreservesRootPosition() {
        val zeroOffsetPose =
            """
            HIERARCHY
            ROOT mPelvis
            {
              OFFSET 0.0 0.0 0.0
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
            }
            MOTION
            Frames: 1
            Frame Time: 0.1
            2.0 -10.0 5.0  0.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        val decoded = AnimDecoder.decode(BvhToAnimCompiler.compile(zeroOffsetPose))
        assertEquals(listOf("mPelvis"), decoded.joints.map { it.name })
        val pelvis = decoded.joints[0]
        assertEquals(0, pelvis.rotations.size)
        assertEquals(1, pelvis.positions.size)
        assertEquals(5f * 0.0254f, pelvis.positions[0].position.x, 1e-3f)
        assertEquals(2f * 0.0254f, pelvis.positions[0].position.y, 1e-3f)
        assertEquals(-10f * 0.0254f, pelvis.positions[0].position.z, 1e-3f)
    }

    @Test
    fun singleFramePosePreservesNonRootBentoJointTranslations() {
        val bentoPose =
            """
            HIERARCHY
            ROOT hips
            {
              OFFSET 0.0 40.0 0.0
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
              JOINT mFaceLipUpperCenter
              {
                OFFSET 0.0 2.0 3.0
                CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 0.5 0.0
                }
              }
              JOINT mFaceCheekLeft
              {
                OFFSET 1.5 1.0 2.0
                CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 0.5 0.0
                }
              }
            }
            MOTION
            Frames: 1
            Frame Time: 0.1
            0.0 40.0 0.0  0.0 0.0 0.0  1.0 2.5 3.0  0.0 0.0 0.0  1.5 1.0 2.0  0.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        val decoded = AnimDecoder.decode(BvhToAnimCompiler.compile(bentoPose))
        assertEquals(listOf("mFaceLipUpperCenter"), decoded.joints.map { it.name })

        val lip = decoded.joints[0]
        assertEquals(0, lip.rotations.size)
        assertEquals(1, lip.positions.size)
        // deltaBvh = (1.0, 0.5, 0.0) in -> SL (x=0, y=1.0in, z=0.5in)
        assertEquals(0f, lip.positions[0].position.x, 1e-3f)
        assertEquals(1.0f * 0.0254f, lip.positions[0].position.y, 1e-3f)
        assertEquals(0.5f * 0.0254f, lip.positions[0].position.z, 1e-3f)
    }

    @Test
    fun singleFramePoseMasksJointOffsetToDeclaredPositionChannels() {
        val partialChannelsPose =
            """
            HIERARCHY
            ROOT hips
            {
              OFFSET 0.0 40.0 0.0
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
              JOINT mFaceJaw
              {
                OFFSET 1.0 4.0 2.0
                CHANNELS 4 Yposition Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 -1.0 0.0
                }
              }
              JOINT mFaceTongueBase
              {
                OFFSET 3.0 5.0 6.0
                CHANNELS 4 Yposition Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 0.0 1.0
                }
              }
            }
            MOTION
            Frames: 1
            Frame Time: 0.1
            0.0 40.0 0.0  0.0 0.0 0.0  3.0  0.0 0.0 0.0  5.0  0.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        val decoded = AnimDecoder.decode(BvhToAnimCompiler.compile(partialChannelsPose))
        // mFaceTongueBase matches OFFSET.y (5.0) on its only declared axis -> pruned.
        // mFaceJaw moves -1.0in on Yposition; undeclared X/Z axes stay 0 (not -1.0 / -2.0).
        assertEquals(listOf("mFaceJaw"), decoded.joints.map { it.name })

        val jaw = decoded.joints[0]
        assertEquals(0, jaw.rotations.size)
        assertEquals(1, jaw.positions.size)
        assertEquals(0f, jaw.positions[0].position.x, 1e-3f)
        assertEquals(0f, jaw.positions[0].position.y, 1e-3f)
        assertEquals(-1.0f * 0.0254f, jaw.positions[0].position.z, 1e-3f)
    }

    @Test
    fun singleFrameHandlesMissingOffsetMalformedOffsetAndClampsExtremePosition() {
        val noOffsetPose =
            """
            HIERARCHY
            ROOT mPelvis
            {
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
            }
            MOTION
            Frames: 1
            Frame Time: 0.1
            0.0 10.0 0.0  0.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        val noOffsetDecoded = AnimDecoder.decode(BvhToAnimCompiler.compile(noOffsetPose))
        assertEquals(listOf("mPelvis"), noOffsetDecoded.joints.map { it.name })
        assertEquals(10f * 0.0254f, noOffsetDecoded.joints[0].positions[0].position.z, 1e-3f)

        val extremeOffsetPose =
            """
            HIERARCHY
            ROOT mPelvis
            {
              OFFSET 0.0 0.0 0.0
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
            }
            MOTION
            Frames: 1
            Frame Time: 0.1
            0.0 500.0 0.0  0.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        val extremeDecoded = AnimDecoder.decode(BvhToAnimCompiler.compile(extremeOffsetPose))
        assertEquals(KeyframeAnim.MAX_ANIM_POS_EXTENT, extremeDecoded.joints[0].positions[0].position.z, 1e-3f)

        val malformedOffset =
            """
            HIERARCHY
            ROOT mPelvis
            {
              OFFSET 0.0 40.0
              CHANNELS 3 Zrotation Xrotation Yrotation
            }
            MOTION
            Frames: 1
            Frame Time: 0.1
            0.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        assertThrows(IllegalArgumentException::class.java) {
            BvhToAnimCompiler.compile(malformedOffset)
        }

        val nonFiniteOffset =
            """
            HIERARCHY
            ROOT mPelvis
            {
              OFFSET 0.0 NaN 0.0
              CHANNELS 3 Zrotation Xrotation Yrotation
            }
            MOTION
            Frames: 1
            Frame Time: 0.1
            0.0 0.0 0.0
            """.trimIndent().toByteArray(Charsets.UTF_8)

        assertThrows(IllegalArgumentException::class.java) {
            BvhToAnimCompiler.compile(nonFiniteOffset)
        }
    }
}
