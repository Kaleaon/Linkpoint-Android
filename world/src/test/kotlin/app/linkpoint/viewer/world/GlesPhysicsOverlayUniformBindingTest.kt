package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.gles.GlesLitShaders
import app.linkpoint.viewer.world.gles.GlesShaderPair
import app.linkpoint.viewer.world.gles.GlesShaderProfile
import app.linkpoint.viewer.world.gles.bindGlesPhysicsOverlayUniforms
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests verifying that [bindGlesPhysicsOverlayUniforms] binds the exact uniform
 * names, GLSL types, `FrameUniforms` UBO gating, and inherited fragment-state resets required by
 * [GlesLitShaders.primUnlitShader] on both OpenGL ES 2.0 and OpenGL ES 3.0.
 */
class GlesPhysicsOverlayUniformBindingTest {

    private class RecordingUniformSink(
        private val availableUniforms: Map<String, Int>,
    ) {
        val queriedNames = ArrayList<String>()
        val mat4Uploads = LinkedHashMap<String, FloatArray>()
        val floatUploads = LinkedHashMap<String, Float>()
        val vec2Uploads = LinkedHashMap<String, Pair<Float, Float>>()
        val vec4Uploads = LinkedHashMap<String, List<Float>>()
        val intUploads = LinkedHashMap<String, Int>()
        val boundTextures = ArrayList<Int>()
        private val locToName = availableUniforms.entries.associate { (k, v) -> v to k }

        fun locationOf(name: String): Int {
            queriedNames += name
            return availableUniforms[name] ?: -1
        }

        fun uploadMat4(loc: Int, value: FloatArray) {
            val name = locToName[loc] ?: error("Unexpected mat4 upload to location $loc")
            mat4Uploads[name] = value.copyOf()
        }

        fun uploadFloat(loc: Int, value: Float) {
            val name = locToName[loc] ?: error("Unexpected float upload to location $loc")
            floatUploads[name] = value
        }

        fun uploadVec2(loc: Int, x: Float, y: Float) {
            val name = locToName[loc] ?: error("Unexpected vec2 upload to location $loc")
            vec2Uploads[name] = x to y
        }

        fun uploadVec4(loc: Int, x: Float, y: Float, z: Float, w: Float) {
            val name = locToName[loc] ?: error("Unexpected vec4 upload to location $loc")
            vec4Uploads[name] = listOf(x, y, z, w)
        }

        fun uploadInt(loc: Int, value: Int) {
            val name = locToName[loc] ?: error("Unexpected int upload to location $loc")
            intUploads[name] = value
        }

        fun bindTextureUnit0(textureId: Int) {
            boundTextures += textureId
        }
    }

    private fun extractStandaloneUniformTypes(shader: GlesShaderPair): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val pattern = Regex("""^\s*uniform\s+(?:(?:lowp|mediump|highp|HIGHP)\s+)?(\w+)\s+(\w+)\s*;""")
        for (source in listOf(shader.vertexSource, shader.fragmentSource)) {
            for (line in source.lineSequence()) {
                val match = pattern.find(line) ?: continue
                val type = match.groupValues[1]
                val name = match.groupValues[2]
                result[name] = type
            }
        }
        return result
    }

    private fun bindWithSink(
        sink: RecordingUniformSink,
        usesFrameUbo: Boolean,
        viewProj: FloatArray = FloatArray(16) { it.toFloat() },
        whiteTextureId: Int = 42,
        directToneMap: Boolean = true,
    ) {
        bindGlesPhysicsOverlayUniforms(
            usesFrameUbo = usesFrameUbo,
            viewProj = viewProj,
            whiteTextureId = whiteTextureId,
            directToneMap = directToneMap,
            uniformLocation = sink::locationOf,
            uploadMat4 = sink::uploadMat4,
            uploadFloat = sink::uploadFloat,
            uploadVec2 = sink::uploadVec2,
            uploadVec4 = sink::uploadVec4,
            uploadInt = sink::uploadInt,
            bindTextureUnit0 = sink::bindTextureUnit0,
        )
    }

    @Test
    fun `es2 binds standalone viewProj and toneMapEnabled, vec2 uUvRot, uTex, and resets fragment flags`() {
        val shader = GlesLitShaders.primUnlitShader(isEs3 = false)
        val declared = extractStandaloneUniformTypes(shader)
        val locations = declared.keys.withIndex().associate { (index, name) -> name to (index + 1) }
        val viewProj = FloatArray(16) { (it + 1).toFloat() }
        val sink = RecordingUniformSink(locations)

        bindWithSink(sink, usesFrameUbo = false, viewProj = viewProj, whiteTextureId = 77, directToneMap = true)

        assertArrayEquals(viewProj, sink.mat4Uploads["uViewProj"], 0f)
        assertEquals(1f, sink.floatUploads["uToneMapEnabled"])
        assertEquals(listOf(1f, 1f, 0f, 0f), sink.vec4Uploads["uUvTransform"])
        assertEquals(1f to 0f, sink.vec2Uploads["uUvRot"])
        assertEquals(0.15f, sink.floatUploads["uGlow"])
        assertEquals(0f, sink.floatUploads["uAlphaCutoff"])
        assertEquals(0f, sink.floatUploads["uPremulAlpha"])
        assertEquals(0f, sink.floatUploads["uTexFlipY"])
        assertNull("ES 2.0 shader has no uColorTexLinear so no upload should occur", sink.vec2Uploads["uColorTexLinear"])
        assertEquals(0, sink.intUploads["uTex"])
        assertEquals(listOf(77), sink.boundTextures)

        // Removed absent uniform names must never be queried.
        assertFalse("uDirectToneMap" in sink.queriedNames)
        assertFalse("uUseSkin" in sink.queriedNames)
        assertFalse("uBaseTex" in sink.queriedNames)
    }

    @Test
    fun `es2 uploads zero to uToneMapEnabled when directToneMap is false`() {
        val shader = GlesLitShaders.primUnlitShader(isEs3 = false)
        val declared = extractStandaloneUniformTypes(shader)
        val locations = declared.keys.withIndex().associate { (index, name) -> name to (index + 1) }
        val sink = RecordingUniformSink(locations)

        bindWithSink(sink, usesFrameUbo = false, directToneMap = false)

        assertEquals(0f, sink.floatUploads["uToneMapEnabled"])
    }

    @Test
    fun `es3 gates standalone frame uniforms behind usesFrameUbo and resets uColorTexLinear`() {
        val shader = GlesLitShaders.primUnlitShader(isEs3 = true)
        val declared = extractStandaloneUniformTypes(shader)
        val locations = declared.keys.withIndex().associate { (index, name) -> name to (index + 1) }
        val sink = RecordingUniformSink(locations)

        bindWithSink(sink, usesFrameUbo = true, whiteTextureId = 99, directToneMap = true)

        assertFalse("uViewProj" in sink.queriedNames)
        assertFalse("uToneMapEnabled" in sink.queriedNames)
        assertTrue(sink.mat4Uploads.isEmpty())
        assertNull(sink.floatUploads["uToneMapEnabled"])

        assertEquals(listOf(1f, 1f, 0f, 0f), sink.vec4Uploads["uUvTransform"])
        assertEquals(1f to 0f, sink.vec2Uploads["uUvRot"])
        assertEquals(0.15f, sink.floatUploads["uGlow"])
        assertEquals(0f, sink.floatUploads["uAlphaCutoff"])
        assertEquals(0f, sink.floatUploads["uPremulAlpha"])
        assertEquals(0f, sink.floatUploads["uTexFlipY"])
        assertEquals(0f to 0f, sink.vec2Uploads["uColorTexLinear"])
        assertEquals(0, sink.intUploads["uTex"])
        assertEquals(listOf(99), sink.boundTextures)

        assertFalse("uDirectToneMap" in sink.queriedNames)
        assertFalse("uUseSkin" in sink.queriedNames)
        assertFalse("uBaseTex" in sink.queriedNames)
    }

    @Test
    fun `all uploaded uniforms match GLSL declarations and types in primUnlitShader for ES2 and ES3`() {
        val configs = listOf(
            Triple(false, GlesShaderProfile.STANDARD, false),
            Triple(true, GlesShaderProfile.STANDARD, true),
            Triple(true, GlesShaderProfile.CONSTRAINED, true),
        )
        for ((isEs3, profile, usesFrameUbo) in configs) {
            val shader = GlesLitShaders.primUnlitShader(isEs3 = isEs3, profile = profile)
            val declared = extractStandaloneUniformTypes(shader)
            val locations = declared.keys.withIndex().associate { (index, name) -> name to (index + 1) }
            val sink = RecordingUniformSink(locations)

            bindWithSink(sink, usesFrameUbo = usesFrameUbo, directToneMap = true)

            for (name in sink.mat4Uploads.keys) {
                assertEquals("mat4 mismatch for $name (isEs3=$isEs3, profile=$profile)", "mat4", declared[name])
            }
            for (name in sink.floatUploads.keys) {
                assertEquals("float mismatch for $name (isEs3=$isEs3, profile=$profile)", "float", declared[name])
            }
            for (name in sink.vec2Uploads.keys) {
                assertEquals("vec2 mismatch for $name (isEs3=$isEs3, profile=$profile)", "vec2", declared[name])
            }
            for (name in sink.vec4Uploads.keys) {
                assertEquals("vec4 mismatch for $name (isEs3=$isEs3, profile=$profile)", "vec4", declared[name])
            }
            for (name in sink.intUploads.keys) {
                assertEquals("sampler2D mismatch for $name (isEs3=$isEs3, profile=$profile)", "sampler2D", declared[name])
            }
            assertNotNull("uUvRot must be uploaded as vec2", sink.vec2Uploads["uUvRot"])
            assertNotNull("uPremulAlpha must be reset", sink.floatUploads["uPremulAlpha"])
            assertNotNull("uTexFlipY must be reset", sink.floatUploads["uTexFlipY"])
            assertNotNull("uTex must be bound", sink.intUploads["uTex"])
            if (isEs3) {
                assertNotNull("uColorTexLinear must be reset on ES 3.0", sink.vec2Uploads["uColorTexLinear"])
            }
        }
    }
}
