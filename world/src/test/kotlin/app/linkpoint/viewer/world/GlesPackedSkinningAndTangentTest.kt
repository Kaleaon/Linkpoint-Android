package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.DefaultGlesGeometryGlOps
import app.linkpoint.viewer.world.gles.GlesGeometryBuilder
import app.linkpoint.viewer.world.gles.GlesGeometryGlOps
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProfile
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.shared.FlexiScratchBuffers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class GlesPackedSkinningAndTangentTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class RecordedAttribPointer(
        val index: Int,
        val size: Int,
        val type: Int,
        val normalized: Boolean,
        val stride: Int,
        val offset: Int,
    )

    private class RecordingGlesGeometryGlOps : GlesGeometryGlOps {
        private var nextBuffer = 10
        private var nextVao = 100
        val enabledAttribs = ArrayList<Int>()
        val attribPointers = ArrayList<RecordedAttribPointer>()

        override fun glGenBuffer(): Int = nextBuffer++

        override fun glDeleteBuffer(bufferId: Int) = Unit

        override fun glBindBuffer(target: Int, buffer: Int) = Unit

        override fun glBufferData(target: Int, size: Int, data: ByteBuffer?, usage: Int) = Unit

        override fun glBufferSubData(target: Int, offset: Int, size: Int, data: ByteBuffer) = Unit

        override fun glGenVertexArray(): Int = nextVao++

        override fun glDeleteVertexArray(vaoId: Int) = Unit

        override fun glBindVertexArray(vao: Int) = Unit

        override fun glEnableVertexAttribArray(index: Int) {
            val _ = enabledAttribs.add(index)
        }

        override fun glVertexAttribPointer(
            index: Int,
            size: Int,
            type: Int,
            normalized: Boolean,
            stride: Int,
            offset: Int,
        ) {
            val _ = attribPointers.add(RecordedAttribPointer(index, size, type, normalized, stride, offset))
        }

        override fun glGetError(): Int = GLES20.GL_NO_ERROR
    }

    @After
    fun restoreDefaultGlOps() {
        GlesGeometryBuilder.glOps = DefaultGlesGeometryGlOps
        GlesGeometryBuilder.releaseScratchBuffers()
    }

    @Test
    fun `quantizeBoneWeightsToBytes normalizes arbitrary weights to exact sum 255 with clean fallback`() {
        val cases = listOf(
            floatArrayOf(1f, 0f, 0f, 0f) to intArrayOf(255, 0, 0, 0),
            floatArrayOf(0.75f, 0.25f, 0f, 0f) to intArrayOf(191, 64, 0, 0),
            floatArrayOf(1f / 3f, 1f / 3f, 1f / 3f, 0f) to intArrayOf(85, 85, 85, 0),
            floatArrayOf(0.25f, 0.25f, 0.25f, 0.25f) to intArrayOf(64, 64, 64, 63),
            floatArrayOf(0f, 0f, 0f, 0f) to intArrayOf(255, 0, 0, 0),
            floatArrayOf(-1f, -2f, Float.NaN, Float.POSITIVE_INFINITY) to intArrayOf(255, 0, 0, 0),
            floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f) to intArrayOf(26, 51, 76, 102),
        )
        val out = ByteArray(4)
        for ((input, expected) in cases) {
            GlesGeometryBuilder.quantizeBoneWeightsToBytes(
                input[0],
                input[1],
                input[2],
                input[3],
                out,
                0,
            )
            val actual = IntArray(4) { out[it].toInt() and 0xFF }
            assertEquals("Quantized weights must sum to exactly 255 for ${input.toList()}", 255, actual.sum())
            for (k in 0 until 4) {
                assertEquals("Slot $k mismatch for ${input.toList()}", expected[k], actual[k])
            }
        }

        // Round-trip error check across varied normalized tuples.
        val randomCases = listOf(
            floatArrayOf(0.61f, 0.29f, 0.07f, 0.03f),
            floatArrayOf(0.01f, 0.02f, 0.96f, 0.01f),
            floatArrayOf(0.5f, 0.5f, 0f, 0f),
            floatArrayOf(2f, 3f, 5f, 7f),
        )
        for (weights in randomCases) {
            GlesGeometryBuilder.quantizeBoneWeightsToBytes(weights[0], weights[1], weights[2], weights[3], out, 0)
            val sum = weights.sum()
            val bytes = IntArray(4) { out[it].toInt() and 0xFF }
            assertEquals(255, bytes.sum())
            for (k in 0 until 4) {
                val expectedNorm = weights[k] / sum
                val actualNorm = bytes[k] / 255f
                assertTrue(
                    "Round-trip quantization error exceeded 1/255: expected=$expectedNorm actual=$actualNorm",
                    abs(expectedNorm - actualNorm) <= (1f / 255f) + 1e-5f,
                )
            }
        }
    }

    @Test
    fun `packRigged clamps bone indices to 255 and keeps rigged stride under 64 bytes`() {
        assertEquals(48, GlesGeometryBuilder.STATIC_STRIDE)
        assertEquals(56, GlesGeometryBuilder.RIGGED_STRIDE)
        assertTrue(GlesGeometryBuilder.RIGGED_STRIDE < 64)

        val face = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                0f, 0f, 0f,
                1f, 0f, 0f,
                0f, 1f, 0f,
            ),
            normals = floatArrayOf(
                0f, 0f, 1f,
                0f, 0f, 1f,
                0f, 0f, 1f,
            ),
            uvs = floatArrayOf(
                0f,
                0f,
                1f,
                0f,
                0f,
                1f,
            ),
            indices = intArrayOf(0, 1, 2),
            skinJoints = intArrayOf(
                -5, 200, 300, 512,
                0, 254, 255, 256,
                10, 20, 30, 40,
            ),
            skinWeights = floatArrayOf(
                0.2f, 0.3f, 0.4f, 0.1f,
                1f, 0f, 0f, 0f,
                0.25f, 0.25f, 0.25f, 0.25f,
            ),
        )
        val packed = GlesGeometryBuilder.packRigged(face, maxBoneIndex = 400, isEs3 = true)
        assertNotNull(packed)
        packed!!
        val buf = packed.vertexBuffer
        val stride = GlesGeometryBuilder.RIGGED_STRIDE
        assertEquals(3 * stride, buf.remaining())

        // Vertex 0 joints clamped to [0, 255].
        assertEquals(0, buf.get(48).toInt() and 0xFF)
        assertEquals(200, buf.get(49).toInt() and 0xFF)
        assertEquals(255, buf.get(50).toInt() and 0xFF)
        assertEquals(255, buf.get(51).toInt() and 0xFF)
        // Vertex 1 joints clamped to [0, 255].
        assertEquals(0, buf.get(stride + 48).toInt() and 0xFF)
        assertEquals(254, buf.get(stride + 49).toInt() and 0xFF)
        assertEquals(255, buf.get(stride + 50).toInt() and 0xFF)
        assertEquals(255, buf.get(stride + 51).toInt() and 0xFF)

        for (v in 0 until 3) {
            val wSum = (0 until 4).sumOf { buf.get(v * stride + 52 + it).toInt() and 0xFF }
            assertEquals("Vertex $v quantized weights must sum to 255", 255, wSum)
        }
    }

    @Test
    fun `packStatic computes right-handed, mirrored, and degenerate-fallback vertex tangents`() {
        // 1. Standard right-handed quad in XY plane with +Z normal, +X tangent, +Y bitangent -> w = +1.
        val rhQuad = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                0f, 0f, 0f,
                1f, 0f, 0f,
                0f, 1f, 0f,
            ),
            normals = floatArrayOf(
                0f, 0f, 1f,
                0f, 0f, 1f,
                0f, 0f, 1f,
            ),
            uvs = floatArrayOf(
                0f,
                0f,
                1f,
                0f,
                0f,
                1f,
            ),
            indices = intArrayOf(0, 1, 2),
        )
        val packedRh = GlesGeometryBuilder.packStatic(rhQuad, isEs3 = true)!!
        val rhBuf = packedRh.vertexBuffer.duplicate().order(ByteOrder.nativeOrder())
        for (v in 0 until 3) {
            val base = v * GlesGeometryBuilder.STATIC_STRIDE + 32
            assertEquals(1f, rhBuf.getFloat(base), 1e-4f)
            assertEquals(0f, rhBuf.getFloat(base + 4), 1e-4f)
            assertEquals(0f, rhBuf.getFloat(base + 8), 1e-4f)
            assertEquals(1f, rhBuf.getFloat(base + 12), 1e-4f)
        }

        // 2. Mirrored UV quad (U flipped: +X goes from U=1 to U=0) -> tangent = (-1, 0, 0), w = -1.
        val mirroredQuad = MeshFace(
            faceIndex = 0,
            positions = rhQuad.positions,
            normals = rhQuad.normals,
            uvs = floatArrayOf(
                1f,
                0f,
                0f,
                0f,
                1f,
                1f,
            ),
            indices = intArrayOf(0, 1, 2),
        )
        val packedMirrored = GlesGeometryBuilder.packStatic(mirroredQuad, isEs3 = true)!!
        val mBuf = packedMirrored.vertexBuffer.duplicate().order(ByteOrder.nativeOrder())
        for (v in 0 until 3) {
            val base = v * GlesGeometryBuilder.STATIC_STRIDE + 32
            assertEquals(-1f, mBuf.getFloat(base), 1e-4f)
            assertEquals(0f, mBuf.getFloat(base + 4), 1e-4f)
            assertEquals(0f, mBuf.getFloat(base + 8), 1e-4f)
            assertEquals(-1f, mBuf.getFloat(base + 12), 1e-4f)
        }

        // 3. Degenerate UV mesh (all UVs identical) -> finite unit orthonormal fallback perpendicular to N.
        val degenerateFace = MeshFace(
            faceIndex = 0,
            positions = rhQuad.positions,
            normals = floatArrayOf(
                0f, 0f, 1f,
                1f, 0f, 0f,
                0f, 0f, 0f, // zero normal falls back to (0, 0, 1)
            ),
            uvs = floatArrayOf(
                0.5f,
                0.5f,
                0.5f,
                0.5f,
                0.5f,
                0.5f,
            ),
            indices = intArrayOf(0, 1, 2),
        )
        val packedDeg = GlesGeometryBuilder.packStatic(degenerateFace, isEs3 = true)!!
        val dBuf = packedDeg.vertexBuffer.duplicate().order(ByteOrder.nativeOrder())
        val expectedNormals = arrayOf(
            floatArrayOf(0f, 0f, 1f),
            floatArrayOf(1f, 0f, 0f),
            floatArrayOf(0f, 0f, 1f),
        )
        for (v in 0 until 3) {
            val base = v * GlesGeometryBuilder.STATIC_STRIDE + 32
            val tx = dBuf.getFloat(base)
            val ty = dBuf.getFloat(base + 4)
            val tz = dBuf.getFloat(base + 8)
            val tw = dBuf.getFloat(base + 12)
            assertTrue(tx.isFinite() && ty.isFinite() && tz.isFinite() && tw.isFinite())
            val len = sqrt(tx * tx + ty * ty + tz * tz)
            assertEquals("Degenerate fallback tangent must be unit length", 1f, len, 1e-4f)
            val n = expectedNormals[v]
            val dot = tx * n[0] + ty * n[1] + tz * n[2]
            assertEquals("Degenerate fallback tangent must be orthogonal to N", 0f, dot, 1e-4f)
            assertEquals(1f, tw, 1e-4f)
        }
    }

    @Test
    fun `VAO setup and non-VAO draw bindings configure tangent floats and packed unsigned-byte skinning`() {
        val recordingOps = RecordingGlesGeometryGlOps()
        GlesGeometryBuilder.glOps = recordingOps

        val staticFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val staticBuf = GlesGeometryBuilder.uploadStatic(staticFace, isEs3 = true)
        assertNotNull(staticBuf)
        assertEquals(
            listOf(
                RecordedAttribPointer(GlesShaderCatalog.ATTR_POSITION, 3, GLES20.GL_FLOAT, false, 48, 0),
                RecordedAttribPointer(GlesShaderCatalog.ATTR_NORMAL, 3, GLES20.GL_FLOAT, false, 48, 12),
                RecordedAttribPointer(GlesShaderCatalog.ATTR_UV, 2, GLES20.GL_FLOAT, false, 48, 24),
                RecordedAttribPointer(GlesShaderCatalog.ATTR_TANGENT, 4, GLES20.GL_FLOAT, false, 48, 32),
            ),
            recordingOps.attribPointers,
        )

        recordingOps.enabledAttribs.clear()
        recordingOps.attribPointers.clear()

        val riggedFace = MeshFace(
            faceIndex = 0,
            positions = staticFace.positions,
            normals = staticFace.normals,
            uvs = staticFace.uvs,
            indices = staticFace.indices,
            skinJoints = intArrayOf(0, 1, 2, 3, 0, 1, 2, 3, 0, 1, 2, 3),
            skinWeights = floatArrayOf(1f, 0f, 0f, 0f, 0.5f, 0.5f, 0f, 0f, 0.25f, 0.25f, 0.25f, 0.25f),
        )
        val riggedBuf = GlesGeometryBuilder.uploadRigged(riggedFace, maxBoneIndex = 31, isEs3 = true)
        assertNotNull(riggedBuf)
        val expectedRiggedPointers = listOf(
            RecordedAttribPointer(GlesShaderCatalog.ATTR_POSITION, 3, GLES20.GL_FLOAT, false, 56, 0),
            RecordedAttribPointer(GlesShaderCatalog.ATTR_NORMAL, 3, GLES20.GL_FLOAT, false, 56, 12),
            RecordedAttribPointer(GlesShaderCatalog.ATTR_UV, 2, GLES20.GL_FLOAT, false, 56, 24),
            RecordedAttribPointer(GlesShaderCatalog.ATTR_TANGENT, 4, GLES20.GL_FLOAT, false, 56, 32),
            RecordedAttribPointer(GlesShaderCatalog.ATTR_JOINTS, 4, GLES20.GL_UNSIGNED_BYTE, false, 56, 48),
            RecordedAttribPointer(GlesShaderCatalog.ATTR_WEIGHTS, 4, GLES20.GL_UNSIGNED_BYTE, true, 56, 52),
        )
        assertEquals(expectedRiggedPointers, recordingOps.attribPointers)

        // Verify non-VAO draw bindings emit the exact same attribute layout.
        recordingOps.enabledAttribs.clear()
        recordingOps.attribPointers.clear()
        val prog = GlesProgram(
            id = GlesShaderProgramId.RIGGED_MESH,
            handle = 0,
            glslVersionLabel = "gles20",
            maxBones = GlesShaderCatalog.MAX_GPU_BONES_ES2,
        )
        prog.resolveDrawLocations(
            uniformLookup = { -1 },
            attribLookup = { name -> GlesShaderCatalog.canonicalAttribLocation(name) },
        )
        GlesGeometryBuilder.bindNonVaoVertexAttributes(prog, isRigged = true)
        assertEquals(expectedRiggedPointers, recordingOps.attribPointers)
    }

    @Test
    fun `lit and extended shaders use ATTR_TANGENT, skin tangents, and rotate vertex TBN without cotangentFrame`() {
        assertEquals(5, GlesShaderCatalog.ATTR_TANGENT)
        assertEquals(GlesShaderCatalog.ATTR_TANGENT, GlesShaderCatalog.canonicalAttribLocation("aTangent"))

        for (id in listOf(
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.PRIM_LIT_EXT,
            GlesShaderProgramId.RIGGED_MESH,
            GlesShaderProgramId.RIGGED_MESH_EXT,
        )) {
            assertTrue("${id.name} must require aTangent", "aTangent" in GlesShaderCatalog.requiredAttributes(id))

            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true, profile = GlesShaderProfile.STANDARD)
            val es2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)

            assertTrue("${id.name} ES3 VS must declare in vec4 aTangent", es3.vertexSource.contains("in vec4 aTangent;"))
            assertTrue("${id.name} ES3 VS must output out vec4 vTangent", es3.vertexSource.contains("out vec4 vTangent;"))
            assertTrue("${id.name} ES2 VS must declare attribute vec4 aTangent", es2.vertexSource.contains("attribute vec4 aTangent;"))
            assertFalse("${id.name} ES2 FS must stay free of tangentFrame/cotangentFrame", es2.fragmentSource.contains("cotangentFrame"))

            if (id == GlesShaderProgramId.RIGGED_MESH || id == GlesShaderProgramId.RIGGED_MESH_EXT) {
                assertTrue(
                    "${id.name} ES3 VS must skin aTangent.xyz by skinMat",
                    es3.vertexSource.contains("vec3 skinnedTan = mat3(skinMat) * aTangent.xyz;"),
                )
            }

            assertTrue("${id.name} ES3 FS must declare in vec4 vTangent", es3.fragmentSource.contains("in vec4 vTangent;"))
            assertTrue("${id.name} ES3 FS must declare uniform highp vec4 uUvTransform", es3.fragmentSource.contains("uniform highp vec4 uUvTransform;"))
            assertTrue("${id.name} ES3 FS must declare uniform highp vec2 uUvRot", es3.fragmentSource.contains("uniform highp vec2 uUvRot;"))
            assertTrue(
                "${id.name} ES3 FS must define tangentFrame with 2x2 UV Jacobian",
                es3.fragmentSource.contains("mat3 tangentFrame(vec3 N, vec4 tangent, highp mat2 uvJacobian)"),
            )
            assertTrue("${id.name} ES3 FS must compose normal TBN UV Jacobian", es3.fragmentSource.contains("tangentFrame(geomN, geomT, normUvJ)"))
            assertTrue("${id.name} ES3 FS must include teUvJacobian", es3.fragmentSource.contains("teUvJacobian(uKhrNormalXform.zw, uKhrNormalRot)"))
            assertTrue("${id.name} ES3 FS must include khrUvJacobian", es3.fragmentSource.contains("khrUvJacobian(uKhrNormalXform.zw, uKhrNormalRot)"))
            assertFalse("${id.name} ES3 FS must not call cotangentFrame", es3.fragmentSource.contains("cotangentFrame"))
            assertFalse("${id.name} ES3 FS must not use dFdx", es3.fragmentSource.contains("dFdx("))
            assertFalse("${id.name} ES3 FS must not use dFdy", es3.fragmentSource.contains("dFdy("))
        }

        // Instanced lit & extended shaders also propagate aTangent -> vTangent with mirrored handedness guard.
        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.PRIM_LIT_EXT)) {
            val instanced = GlesShaderCatalog.instancedShaderPair(id, profile = GlesShaderProfile.STANDARD)
            assertNotNull(instanced)
            instanced!!
            assertTrue(instanced.vertexSource.contains("in vec4 aTangent;"))
            assertTrue(instanced.vertexSource.contains("out vec4 vTangent;"))
            assertTrue(instanced.vertexSource.contains("vec3 worldTan = mat3(model) * aTangent.xyz;"))
            assertTrue(instanced.vertexSource.contains("float tanSign = determinant(mat3(model)) < 0.0 ? -1.0 : 1.0;"))
            assertTrue(instanced.vertexSource.contains("aTangent.w * tanSign"))
            assertTrue(instanced.fragmentSource.contains("in vec4 vTangent;"))
            assertTrue(instanced.fragmentSource.contains("uniform highp vec4 uUvTransform;"))
            assertTrue(instanced.fragmentSource.contains("uniform highp vec2 uUvRot;"))
            assertFalse(instanced.fragmentSource.contains("cotangentFrame"))
        }

        // Extended PBR shaders compose UV Jacobians for clearcoat normal and anisotropy TBN frames.
        for (id in listOf(GlesShaderProgramId.PRIM_LIT_EXT, GlesShaderProgramId.RIGGED_MESH_EXT)) {
            val extFs = GlesShaderCatalog.shaderPair(id, useEs3 = true, profile = GlesShaderProfile.STANDARD).fragmentSource
            assertTrue(extFs.contains("khrUvJacobian(uKhrClearcoatNormalXform.zw, uKhrClearcoatNormalRot) * faceUvJ"))
            assertTrue(extFs.contains("tangentFrame(geomN, geomT, ccNormUvJ)"))
            assertTrue(extFs.contains("khrUvJacobian(uKhrBaseXform.zw, uKhrBaseRot) * faceUvJ"))
            assertTrue(extFs.contains("tangentFrame(n, geomT, baseUvJ)"))
        }
    }

    @Test
    fun `ES3 vertex shaders flip vTangent handedness when model or skin matrix determinant is negative`() {
        val primVs = GlesShaderCatalog.shaderPair(
            GlesShaderProgramId.PRIM_LIT,
            useEs3 = true,
            profile = GlesShaderProfile.STANDARD,
        ).vertexSource
        assertTrue(primVs.contains("float tanSign = determinant(mat3(uModel)) < 0.0 ? -1.0 : 1.0;"))
        assertTrue(primVs.contains("aTangent.w * tanSign"))

        val instancedVs = GlesShaderCatalog.instancedShaderPair(
            GlesShaderProgramId.PRIM_LIT,
            profile = GlesShaderProfile.STANDARD,
        )!!.vertexSource
        assertTrue(instancedVs.contains("float tanSign = determinant(mat3(model)) < 0.0 ? -1.0 : 1.0;"))
        assertTrue(instancedVs.contains("aTangent.w * tanSign"))

        val riggedVs = GlesShaderCatalog.shaderPair(
            GlesShaderProgramId.RIGGED_MESH,
            useEs3 = true,
            profile = GlesShaderProfile.STANDARD,
        ).vertexSource
        assertTrue(riggedVs.contains("float tanSign = (determinant(mat3(skinMat)) * determinant(mat3(uModel))) < 0.0 ? -1.0 : 1.0;"))
        assertTrue(riggedVs.contains("aTangent.w * tanSign"))

        // ES 2.0 lit shaders do not evaluate normal maps and remain free of determinant/vTangent.
        val es2Prim = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = false)
        assertFalse(es2Prim.vertexSource.contains("vTangent"))
        assertFalse(es2Prim.vertexSource.contains("determinant("))
    }

    @Test
    fun `composed 2x2 UV Jacobian tangentFrame aligns rotated, mirrored, legacy, and degenerate UVs`() {
        // Pure-Kotlin mirror of GLSL teUvJacobian, khrUvJacobian, and tangentFrame(N, tangent, uvJacobian)
        // verifying that T and B match numerical surface derivatives dP/dq_u and dP/dq_v across
        // rotated face UVs, rotated KHR UVs, negative repeat signs, legacy teUv, and zero-determinant fallback.
        data class Mat2(val m00: Float, val m01: Float, val m10: Float, val m11: Float) {
            operator fun times(rhs: Mat2): Mat2 = Mat2(
                m00 = m00 * rhs.m00 + m10 * rhs.m01,
                m01 = m01 * rhs.m00 + m11 * rhs.m01,
                m10 = m00 * rhs.m10 + m10 * rhs.m11,
                m11 = m01 * rhs.m10 + m11 * rhs.m11,
            )
        }

        fun teUvJacobian(repU: Float, repV: Float, cosR: Float, sinR: Float): Mat2 = Mat2(
            m00 = repU * cosR,
            m01 = repV * sinR,
            m10 = -repU * sinR,
            m11 = repV * cosR,
        )

        fun khrUvJacobian(scaleU: Float, scaleV: Float, cosR: Float, sinR: Float): Mat2 = Mat2(
            m00 = scaleU * cosR,
            m01 = -scaleU * sinR,
            m10 = scaleV * sinR,
            m11 = scaleV * cosR,
        )

        fun evalTangentFrame(
            nx: Float,
            ny: Float,
            nz: Float,
            txIn: Float,
            tyIn: Float,
            tzIn: Float,
            twIn: Float,
            j: Mat2,
        ): Pair<FloatArray, FloatArray> {
            val dotTN = txIn * nx + tyIn * ny + tzIn * nz
            var tx = txIn - nx * dotTN
            var ty = tyIn - ny * dotTN
            var tz = tzIn - nz * dotTN
            val tLen = sqrt(tx * tx + ty * ty + tz * tz)
            tx /= tLen
            ty /= tLen
            tz /= tLen
            val hand = if (twIn < 0f) -1f else 1f
            var bx = (ny * tz - nz * ty) * hand
            var by = (nz * tx - nx * tz) * hand
            var bz = (nx * ty - ny * tx) * hand

            val det = j.m00 * j.m11 - j.m10 * j.m01
            if (abs(det) > 1e-8f) {
                val invDet = 1f / det
                val inv0x = j.m11 * invDet
                val inv0y = -j.m01 * invDet
                val inv1x = -j.m10 * invDet
                val inv1y = j.m00 * invDet
                val mtx = tx * inv0x + bx * inv0y
                val mty = ty * inv0x + by * inv0y
                val mtz = tz * inv0x + bz * inv0y
                val mbx = tx * inv1x + bx * inv1y
                val mby = ty * inv1x + by * inv1y
                val mbz = tz * inv1x + bz * inv1y
                val mtLen = sqrt(mtx * mtx + mty * mty + mtz * mtz)
                val mbLen = sqrt(mbx * mbx + mby * mby + mbz * mbz)
                if (mtLen > 1e-6f && mbLen > 1e-6f) {
                    tx = mtx / mtLen
                    ty = mty / mtLen
                    tz = mtz / mtLen
                    bx = mbx / mbLen
                    by = mby / mbLen
                    bz = mbz / mbLen
                }
            }
            return floatArrayOf(tx, ty, tz) to floatArrayOf(bx, by, bz)
        }

        // 1. Face UV rotated +90 deg (cos=0, sin=1): vUv.x = -(aUv.y - 0.5) + 0.5, vUv.y = (aUv.x - 0.5) + 0.5.
        // Increasing vUv.x moves in -aUv.y (-Y); increasing vUv.y moves in +aUv.x (+X).
        val (rotT, rotB) = evalTangentFrame(
            nx = 0f,
            ny = 0f,
            nz = 1f,
            txIn = 1f,
            tyIn = 0f,
            tzIn = 0f,
            twIn = 1f,
            j = khrUvJacobian(1f, 1f, 1f, 0f) * teUvJacobian(1f, 1f, 0f, 1f),
        )
        assertEquals(0f, rotT[0], 1e-5f)
        assertEquals(-1f, rotT[1], 1e-5f)
        assertEquals(1f, rotB[0], 1e-5f)
        assertEquals(0f, rotB[1], 1e-5f)

        // 2. Negative face repeatU (-2, 1) with identity KHR mirrors tangent T -> -X while keeping B -> +Y.
        val (mirT, mirB) = evalTangentFrame(
            nx = 0f,
            ny = 0f,
            nz = 1f,
            txIn = 1f,
            tyIn = 0f,
            tzIn = 0f,
            twIn = 1f,
            j = khrUvJacobian(1f, 1f, 1f, 0f) * teUvJacobian(-2f, 1f, 1f, 0f),
        )
        assertEquals(-1f, mirT[0], 1e-5f)
        assertEquals(0f, mirT[1], 1e-5f)
        assertEquals(0f, mirB[0], 1e-5f)
        assertEquals(1f, mirB[1], 1e-5f)

        // 3. Legacy teUv with negative repeatV (1, -1) and 45-degree rotation.
        val angle = (PI / 4.0).toFloat()
        val c = cos(angle)
        val s = sin(angle)
        val (legT, legB) = evalTangentFrame(
            nx = 0f,
            ny = 0f,
            nz = 1f,
            txIn = 1f,
            tyIn = 0f,
            tzIn = 0f,
            twIn = 1f,
            j = teUvJacobian(1f, -1f, c, s),
        )
        assertEquals(c, legT[0], 1e-5f)
        assertEquals(-s, legT[1], 1e-5f)
        assertEquals(-s, legB[0], 1e-5f)
        assertEquals(-c, legB[1], 1e-5f)

        // 4. Zero-determinant UV Jacobian (zero repeat scale) falls back cleanly to unrotated orthonormal (T, B) without NaN.
        val (degT, degB) = evalTangentFrame(
            nx = 0f,
            ny = 0f,
            nz = 1f,
            txIn = 1f,
            tyIn = 0f,
            tzIn = 0f,
            twIn = 1f,
            j = teUvJacobian(0f, 1f, 1f, 0f),
        )
        assertTrue(degT.all { it.isFinite() })
        assertTrue(degB.all { it.isFinite() })
        assertEquals(1f, degT[0], 1e-5f)
        assertEquals(0f, degT[1], 1e-5f)
        assertEquals(0f, degB[0], 1e-5f)
        assertEquals(1f, degB[1], 1e-5f)
    }

    @Test
    fun `indexed dynamic updateStaticVertices computes UV-derived tangents and reuses scratch buffers`() {
        // Quad on XY plane whose UVs are rotated 90 degrees (+U along +Y, +V along -X).
        // Unindexed fallback tangent for N=(0,0,1) would be (0,1,0) or (-1,0,0), whereas UV-derived tangent
        // must align strictly with +Y = (0, 1, 0) and handedness = +1 (cross((0,0,1),(0,1,0)) = (-1,0,0) = +V).
        val positions = floatArrayOf(
            0f, 0f, 0f,
            1f, 0f, 0f,
            1f, 1f, 0f,
            0f, 1f, 0f,
        )
        val normals = floatArrayOf(
            0f, 0f, 1f,
            0f, 0f, 1f,
            0f, 0f, 1f,
            0f, 0f, 1f,
        )
        val uvs = floatArrayOf(
            0f,
            1f,
            0f,
            0f,
            1f,
            0f,
            1f,
            1f,
        )
        val indices = intArrayOf(0, 1, 2, 0, 2, 3)

        var lastUploadedBytes: ByteArray? = null
        val capturingOps = object : GlesGeometryGlOps {
            override fun glGenBuffer(): Int = 1
            override fun glDeleteBuffer(bufferId: Int) = Unit
            override fun glBindBuffer(target: Int, buffer: Int) = Unit
            override fun glBufferData(target: Int, size: Int, data: ByteBuffer?, usage: Int) = Unit
            override fun glBufferSubData(target: Int, offset: Int, size: Int, data: ByteBuffer) {
                val copy = ByteArray(size)
                val dup = data.duplicate()
                dup.get(copy)
                lastUploadedBytes = copy
            }
            override fun glGenVertexArray(): Int = 0
            override fun glDeleteVertexArray(vaoId: Int) = Unit
            override fun glBindVertexArray(vao: Int) = Unit
            override fun glEnableVertexAttribArray(index: Int) = Unit
            override fun glVertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) = Unit
            override fun glGetError(): Int = GLES20.GL_NO_ERROR
        }
        GlesGeometryBuilder.glOps = capturingOps

        val buffer = GlesMeshBuffer(
            vbo = 42,
            ibo = 43,
            vao = 0,
            indexCount = indices.size,
            vertexCount = 4,
            faceIndex = 0,
            boundsCenter = Vec3(0.5f, 0.5f, 0f),
            boundsHalfExtents = Vec3(0.5f, 0.5f, 1e-4f),
            isRigged = false,
            indexType = GLES20.GL_UNSIGNED_SHORT,
        )
        val pool = NativeBufferPool()
        val flexiScratch = FlexiScratchBuffers().apply { ensureCapacity(4) }
        val cpuSkinScratch = MeshSkinner.CpuSkinScratch().apply { ensureVertexCapacity(4) }
        val tangentsRef = cpuSkinScratch.tangents
        val bitangentsRef = cpuSkinScratch.bitangents
        assertEquals(12, tangentsRef.size)
        assertEquals(12, bitangentsRef.size)

        // Upload with indices + CpuSkinScratch tangent buffers.
        assertTrue(
            GlesGeometryBuilder.updateStaticVertices(
                buffer = buffer,
                vertexCount = 4,
                positions = positions,
                normals = normals,
                uvs = uvs,
                outBoundsMinMax = cpuSkinScratch.boundsMinMax,
                scratchPool = pool,
                indices = indices,
                tangentsScratch = cpuSkinScratch.tangents,
                bitangentsScratch = cpuSkinScratch.bitangents,
            ),
        )
        val indexedBytes = requireNotNull(lastUploadedBytes)
        val indexedBuf = ByteBuffer.wrap(indexedBytes).order(ByteOrder.nativeOrder())
        for (v in 0 until 4) {
            val base = v * GlesGeometryBuilder.STATIC_STRIDE
            val tx = indexedBuf.getFloat(base + 32)
            val ty = indexedBuf.getFloat(base + 36)
            val tz = indexedBuf.getFloat(base + 40)
            val tw = indexedBuf.getFloat(base + 44)
            assertEquals("Indexed dynamic upload must compute UV tangent.x = 0", 0f, tx, 1e-5f)
            assertEquals("Indexed dynamic upload must compute UV tangent.y = +1", 1f, ty, 1e-5f)
            assertEquals("Indexed dynamic upload must compute UV tangent.z = 0", 0f, tz, 1e-5f)
            assertEquals("Indexed dynamic upload must preserve UV handedness = +1", 1f, tw, 1e-5f)
        }

        // Subsequent ensureVertexCapacity for same/smaller mesh reuses the exact tangent/bitangent scratch arrays.
        cpuSkinScratch.ensureVertexCapacity(4)
        assertSame(tangentsRef, cpuSkinScratch.tangents)
        assertSame(bitangentsRef, cpuSkinScratch.bitangents)

        // Upload with FlexiScratchBuffers produces identical UV-derived tangents.
        assertTrue(
            GlesGeometryBuilder.updateStaticVertices(
                buffer = buffer,
                vertexCount = 4,
                positions = positions,
                normals = normals,
                uvs = uvs,
                outBoundsMinMax = flexiScratch.boundsMinMax,
                scratchPool = pool,
                indices = indices,
                tangentsScratch = flexiScratch.tangents,
                bitangentsScratch = flexiScratch.bitangents,
            ),
        )
        val flexiBytes = requireNotNull(lastUploadedBytes)
        assertTrue(indexedBytes.contentEquals(flexiBytes))

        // Contrast with unindexed fallback (indices = null), which falls back to normal-orthogonal tangent (-1,0,0)/(0,-1,0) != (0,1,0).
        assertTrue(
            GlesGeometryBuilder.updateStaticVertices(
                buffer = buffer,
                vertexCount = 4,
                positions = positions,
                normals = normals,
                uvs = uvs,
                outBoundsMinMax = flexiScratch.boundsMinMax,
                scratchPool = pool,
                indices = null,
            ),
        )
        val unindexedBuf = ByteBuffer.wrap(requireNotNull(lastUploadedBytes)).order(ByteOrder.nativeOrder())
        val fallbackTy = unindexedBuf.getFloat(36)
        assertFalse("Unindexed fallback tangent should differ from UV-derived +Y tangent", abs(fallbackTy - 1f) < 1e-3f)

        // clear() releases tangent/bitangent high-water-mark arrays.
        cpuSkinScratch.clear()
        assertEquals(0, cpuSkinScratch.tangents.size)
        assertEquals(0, cpuSkinScratch.bitangents.size)
    }
}
