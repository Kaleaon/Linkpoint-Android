package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

class AnimDecoderTest {

    @Test
    fun decodesLegacyV01RotationPositionAndConstraints() {
        val bytes = buildLegacyV01Anim(
            basePriority = 3,
            duration = 2.5f,
            emoteName = "Express_Smile",
            loopInPoint = 0.25f,
            loopOutPoint = 2.0f,
            loop = true,
            easeInDuration = 0.2f,
            easeOutDuration = 0.3f,
            handPose = 2,
            joints = listOf(
                RawV01Joint(
                    name = "mPelvis",
                    priority = 4,
                    rotKeys = listOf(
                        RawV01Key(0.0f, 0f, 0f, 0f),
                        RawV01Key(1.25f, 0.5f, 0.5f, 0.5f),
                        // Unnormalized xyz with squared norm > 1 -> qw clamped to 0, vector normalized
                        RawV01Key(2.5f, 0.8f, 0.8f, 0.0f),
                    ),
                    posKeys = listOf(
                        RawV01Key(0.0f, 0.0f, 0.0f, 0.0f),
                        RawV01Key(2.5f, 0.25f, -0.5f, 1.125f),
                    ),
                ),
                RawV01Joint(
                    name = "mHead",
                    priority = 3,
                    rotKeys = listOf(
                        RawV01Key(0.5f, 0f, 0f, 0.70710677f),
                    ),
                    posKeys = emptyList(),
                ),
            ),
            constraints = listOf(
                KeyframeAnim.AnimConstraint(
                    chainLength = 2,
                    constraintType = 1,
                    sourceVolume = "L_HAND",
                    sourceOffset = Vec3(0.01f, 0.02f, 0.03f),
                    targetVolume = "R_HAND",
                    targetOffset = Vec3(-0.04f, 0.05f, -0.06f),
                    targetDir = Vec3(0f, 0f, 1f),
                    easeInStart = 0.1f,
                    easeInStop = 0.4f,
                    easeOutStart = 1.8f,
                    easeOutStop = 2.4f,
                ),
            ),
        )

        val decoded = AnimDecoder.decode(bytes)
        assertEquals(0, decoded.version)
        assertEquals(1, decoded.subVersion)
        assertEquals(3, decoded.basePriority)
        assertEquals(2.5f, decoded.duration, 1e-6f)
        assertEquals("Express_Smile", decoded.emoteName)
        assertEquals(0.25f, decoded.loopInPoint, 1e-6f)
        assertEquals(2.0f, decoded.loopOutPoint, 1e-6f)
        assertTrue(decoded.loop)
        assertEquals(0.2f, decoded.easeInDuration, 1e-6f)
        assertEquals(0.3f, decoded.easeOutDuration, 1e-6f)
        assertEquals(2, decoded.handPose)

        assertEquals(2, decoded.joints.size)

        val pelvis = decoded.joints[0]
        assertEquals("mPelvis", pelvis.name)
        assertEquals(4, pelvis.priority)
        assertEquals(3, pelvis.rotations.size)

        // Key 0: identity
        assertEquals(0.0f, pelvis.rotations[0].time, 1e-6f)
        assertEquals(0f, pelvis.rotations[0].rotation.x, 1e-6f)
        assertEquals(0f, pelvis.rotations[0].rotation.y, 1e-6f)
        assertEquals(0f, pelvis.rotations[0].rotation.z, 1e-6f)
        assertEquals(1f, pelvis.rotations[0].rotation.w, 1e-6f)

        // Key 1: (0.5, 0.5, 0.5) -> qw reconstructed as 0.5
        assertEquals(1.25f, pelvis.rotations[1].time, 1e-6f)
        assertEquals(0.5f, pelvis.rotations[1].rotation.x, 1e-6f)
        assertEquals(0.5f, pelvis.rotations[1].rotation.y, 1e-6f)
        assertEquals(0.5f, pelvis.rotations[1].rotation.z, 1e-6f)
        assertEquals(0.5f, pelvis.rotations[1].rotation.w, 1e-6f)

        // Key 2: (0.8, 0.8, 0) -> qw=0, normalized to (1/sqrt(2), 1/sqrt(2), 0, 0)
        val invSqrt2 = 1f / sqrt(2f)
        assertEquals(2.5f, pelvis.rotations[2].time, 1e-6f)
        assertEquals(invSqrt2, pelvis.rotations[2].rotation.x, 1e-5f)
        assertEquals(invSqrt2, pelvis.rotations[2].rotation.y, 1e-5f)
        assertEquals(0f, pelvis.rotations[2].rotation.z, 1e-6f)
        assertEquals(0f, pelvis.rotations[2].rotation.w, 1e-6f)

        // Position keys
        assertEquals(2, pelvis.positions.size)
        assertEquals(0.0f, pelvis.positions[0].time, 1e-6f)
        assertEquals(Vec3(0f, 0f, 0f), pelvis.positions[0].position)
        assertEquals(2.5f, pelvis.positions[1].time, 1e-6f)
        assertEquals(0.25f, pelvis.positions[1].position.x, 1e-6f)
        assertEquals(-0.5f, pelvis.positions[1].position.y, 1e-6f)
        assertEquals(1.125f, pelvis.positions[1].position.z, 1e-6f)

        // Second joint verifies buffer alignment after first joint's F32 keys
        val head = decoded.joints[1]
        assertEquals("mHead", head.name)
        assertEquals(1, head.rotations.size)
        assertEquals(0.5f, head.rotations[0].time, 1e-6f)
        assertEquals(invSqrt2, head.rotations[0].rotation.z, 1e-5f)
        assertEquals(invSqrt2, head.rotations[0].rotation.w, 1e-5f)

        // Constraints block aligned cleanly after F32 joint tracks
        assertEquals(1, decoded.constraints.size)
        val c = decoded.constraints[0]
        assertEquals(2, c.chainLength)
        assertEquals(1, c.constraintType)
        assertEquals("L_HAND", c.sourceVolume)
        assertEquals(0.01f, c.sourceOffset.x, 1e-6f)
        assertEquals(0.02f, c.sourceOffset.y, 1e-6f)
        assertEquals(0.03f, c.sourceOffset.z, 1e-6f)
        assertEquals("R_HAND", c.targetVolume)
        assertEquals(-0.04f, c.targetOffset.x, 1e-6f)
        assertEquals(0.05f, c.targetOffset.y, 1e-6f)
        assertEquals(-0.06f, c.targetOffset.z, 1e-6f)
        assertEquals(1f, c.targetDir.z, 1e-6f)
        assertEquals(0.1f, c.easeInStart, 1e-6f)
        assertEquals(0.4f, c.easeInStop, 1e-6f)
        assertEquals(1.8f, c.easeOutStart, 1e-6f)
        assertEquals(2.4f, c.easeOutStop, 1e-6f)
    }

    @Test
    fun sanitizesNonFiniteLegacyV01FloatKeyframes() {
        val bytes = buildLegacyV01Anim(
            duration = 2.0f,
            joints = listOf(
                RawV01Joint(
                    name = "mTorso",
                    priority = 3,
                    rotKeys = listOf(
                        RawV01Key(Float.NaN, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
                        RawV01Key(Float.POSITIVE_INFINITY, 1e25f, 0f, 0f),
                        RawV01Key(-1.0f, 0f, 0.5f, Float.NaN),
                    ),
                    posKeys = listOf(
                        RawV01Key(Float.NaN, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
                    ),
                ),
            ),
        )

        val decoded = AnimDecoder.decode(bytes)
        val track = decoded.joints[0]

        // Key 0: all non-finite -> time=0, identity quaternion
        assertEquals(0f, track.rotations[0].time, 1e-6f)
        assertEquals(Quat.IDENTITY, track.rotations[0].rotation)

        // Key 1: huge finite value whose norm overflows -> fallback to finite unit quaternion (IDENTITY)
        assertEquals(0f, track.rotations[1].time, 1e-6f)
        assertEquals(Quat.IDENTITY, track.rotations[1].rotation)

        // Key 2: negative time sanitized to 0, NaN z sanitized to 0, y=0.5 -> qw=sqrt(0.75)
        assertEquals(0f, track.rotations[2].time, 1e-6f)
        val q2 = track.rotations[2].rotation
        assertTrue(q2.x.isFinite() && q2.y.isFinite() && q2.z.isFinite() && q2.w.isFinite())
        assertEquals(0.5f, q2.y, 1e-6f)
        assertEquals(sqrt(0.75f), q2.w, 1e-6f)

        // Position key: non-finite time and coords sanitized to 0
        assertEquals(0f, track.positions[0].time, 1e-6f)
        assertEquals(Vec3(0f, 0f, 0f), track.positions[0].position)
    }

    @Test
    fun rejectsUnsupportedVersionsIncluding1_1() {
        for ((major, minor) in listOf(1 to 1, 0 to 0, 2 to 0, 1 to 2)) {
            val bytes = buildLegacyV01Anim(version = major, subVersion = minor)
            assertThrows("Expected version $major.$minor to be rejected", IllegalArgumentException::class.java) {
                AnimDecoder.decode(bytes)
            }
        }
    }

    @Test
    fun encodeAlwaysWritesV10HeaderForDecodedLegacyV01Anim() {
        val v01Bytes = buildLegacyV01Anim(
            duration = 1.5f,
            joints = listOf(
                RawV01Joint(
                    name = "mChest",
                    priority = 3,
                    rotKeys = listOf(
                        RawV01Key(0f, 0f, 0f, 0f),
                        RawV01Key(1.5f, 0f, 0f, 0.70710677f),
                    ),
                    posKeys = listOf(
                        RawV01Key(0f, 0f, 0f, 0f),
                        RawV01Key(1.5f, 0.1f, -0.2f, 0.3f),
                    ),
                ),
            ),
        )

        val decodedV01 = AnimDecoder.decode(v01Bytes)
        assertEquals(0, decodedV01.version)
        assertEquals(1, decodedV01.subVersion)

        val reencoded = AnimDecoder.encode(decodedV01)
        val headerBuf = ByteBuffer.wrap(reencoded, 0, 4).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1, headerBuf.short.toInt() and 0xFFFF)
        assertEquals(0, headerBuf.short.toInt() and 0xFFFF)

        val decodedV10 = AnimDecoder.decode(reencoded)
        assertEquals(1, decodedV10.version)
        assertEquals(0, decodedV10.subVersion)
        assertEquals(1.5f, decodedV10.duration, 1e-5f)
        assertEquals(1, decodedV10.joints.size)
        assertEquals(0.7071f, decodedV10.joints[0].rotations[1].rotation.z, 1e-3f)
        assertEquals(0.1f, decodedV10.joints[0].positions[1].position.x, 1e-3f)
        assertEquals(-0.2f, decodedV10.joints[0].positions[1].position.y, 1e-3f)
        assertEquals(0.3f, decodedV10.joints[0].positions[1].position.z, 1e-3f)
    }

    internal data class RawV01Key(val time: Float, val x: Float, val y: Float, val z: Float)

    internal data class RawV01Joint(
        val name: String,
        val priority: Int,
        val rotKeys: List<RawV01Key>,
        val posKeys: List<RawV01Key>,
    )

    companion object {
        internal fun buildLegacyV01Anim(
            version: Int = 0,
            subVersion: Int = 1,
            basePriority: Int = 3,
            duration: Float = 1.0f,
            emoteName: String = "",
            loopInPoint: Float = 0f,
            loopOutPoint: Float = duration,
            loop: Boolean = false,
            easeInDuration: Float = 0f,
            easeOutDuration: Float = 0f,
            handPose: Int = 0,
            joints: List<RawV01Joint> = emptyList(),
            constraints: List<KeyframeAnim.AnimConstraint> = emptyList(),
        ): ByteArray {
            val out = ByteArrayOutputStream()
            fun u8(v: Int) = out.write(v and 0xFF)
            fun u16(v: Int) {
                out.write(v and 0xFF)
                out.write((v ushr 8) and 0xFF)
            }
            fun s32(v: Int) {
                out.write(v and 0xFF)
                out.write((v ushr 8) and 0xFF)
                out.write((v ushr 16) and 0xFF)
                out.write((v ushr 24) and 0xFF)
            }
            fun f32(v: Float) = s32(v.toRawBits())
            fun cstr(s: String) {
                out.write(s.toByteArray(Charsets.UTF_8))
                out.write(0)
            }
            fun fixedStr(s: String, len: Int) {
                val bytes = ByteArray(len)
                val encoded = s.toByteArray(Charsets.UTF_8)
                encoded.copyInto(bytes, endIndex = minOf(encoded.size, len))
                out.write(bytes)
            }

            u16(version)
            u16(subVersion)
            s32(basePriority)
            f32(duration)
            cstr(emoteName)
            f32(loopInPoint)
            f32(loopOutPoint)
            s32(if (loop) 1 else 0)
            f32(easeInDuration)
            f32(easeOutDuration)
            s32(handPose)
            s32(joints.size)
            for (j in joints) {
                cstr(j.name)
                s32(j.priority)
                s32(j.rotKeys.size)
                for (k in j.rotKeys) {
                    f32(k.time)
                    f32(k.x)
                    f32(k.y)
                    f32(k.z)
                }
                s32(j.posKeys.size)
                for (k in j.posKeys) {
                    f32(k.time)
                    f32(k.x)
                    f32(k.y)
                    f32(k.z)
                }
            }
            s32(constraints.size)
            for (c in constraints) {
                u8(c.chainLength)
                u8(c.constraintType)
                fixedStr(c.sourceVolume, 16)
                f32(c.sourceOffset.x)
                f32(c.sourceOffset.y)
                f32(c.sourceOffset.z)
                fixedStr(c.targetVolume, 16)
                f32(c.targetOffset.x)
                f32(c.targetOffset.y)
                f32(c.targetOffset.z)
                f32(c.targetDir.x)
                f32(c.targetDir.y)
                f32(c.targetDir.z)
                f32(c.easeInStart)
                f32(c.easeInStop)
                f32(c.easeOutStart)
                f32(c.easeOutStop)
            }
            return out.toByteArray()
        }
    }
}
