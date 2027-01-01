package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.world.gles.GlesEnvironmentPasses
import app.linkpoint.viewer.world.gles.GlesEnvironmentShaders
import app.linkpoint.viewer.world.gles.GlesParticleOverlayDrawState
import app.linkpoint.viewer.world.gles.GlesShaderPair
import app.linkpoint.viewer.world.gles.GlesShaderProfile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests for [GlesParticleOverlayDrawState] covering ES 2.0 vs ES 3.0 UBO uniform
 * gating, `whiteTextureId` binding, 36-byte interleaved vertex attribute layout, optional
 * `GL_ELEMENT_ARRAY_BUFFER` unbinding, missing-location safety, and guaranteed `GL_CULL_FACE` /
 * `depthMask` / `GL_BLEND` restoration even when a draw callback throws.
 */
class GlesParticleOverlayDrawStateTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class AttribPointerCall(
        val location: Int,
        val size: Int,
        val strideBytes: Int,
        val offsetBytes: Int,
    )

    private class RecordingStateSink(
        private val availableUniforms: Map<String, Int>,
        private val availableAttribs: Map<String, Int> = mapOf(
            "aPosition" to 1,
            "aColor" to 2,
            "aUv" to 3,
            "aParticleParams" to 4,
        ),
    ) {
        val events = ArrayList<String>()
        val queriedUniforms = ArrayList<String>()
        val queriedAttribs = ArrayList<String>()
        val mat4Uploads = LinkedHashMap<String, FloatArray>()
        val floatUploads = LinkedHashMap<String, Float>()
        val intUploads = LinkedHashMap<String, Int>()
        val boundTextures = ArrayList<Int>()
        val enabledAttribs = ArrayList<Int>()
        val disabledAttribs = ArrayList<Int>()
        val vertexAttrib2fCalls = LinkedHashMap<Int, Pair<Float, Float>>()
        val attribPointerCalls = ArrayList<AttribPointerCall>()
        var blendEnabled: Boolean = false
        var cullFaceEnabled: Boolean = true
        var depthMaskEnabled: Boolean = true
        var unbindArrayBufferCalls: Int = 0
        var unbindElementArrayBufferCalls: Int = 0

        private val uniformLocToName = availableUniforms.entries.associate { (k, v) -> v to k }

        fun enableBlend() {
            blendEnabled = true
            events += "enableBlend"
        }

        fun setBlendFunc() {
            events += "setBlendFunc"
        }

        fun setDepthMask(enabled: Boolean) {
            depthMaskEnabled = enabled
            events += "depthMask($enabled)"
        }

        fun disableCullFace() {
            cullFaceEnabled = false
            events += "disableCullFace"
        }

        fun useProgram() {
            events += "useProgram"
        }

        fun uniformLocation(name: String): Int {
            queriedUniforms += name
            return availableUniforms[name] ?: -1
        }

        fun attribLocation(name: String): Int {
            queriedAttribs += name
            return availableAttribs[name] ?: -1
        }

        fun uploadMat4(loc: Int, value: FloatArray) {
            val name = uniformLocToName[loc] ?: error("Unexpected mat4 upload to location $loc")
            mat4Uploads[name] = value.copyOf()
        }

        fun uploadFloat(loc: Int, value: Float) {
            val name = uniformLocToName[loc] ?: error("Unexpected float upload to location $loc")
            floatUploads[name] = value
        }

        fun uploadInt(loc: Int, value: Int) {
            val name = uniformLocToName[loc] ?: error("Unexpected int upload to location $loc")
            intUploads[name] = value
        }

        fun bindTextureUnit0(textureId: Int) {
            boundTextures += textureId
            events += "bindTextureUnit0($textureId)"
        }

        fun enableVertexAttribArray(loc: Int) {
            enabledAttribs += loc
            events += "enableAttrib($loc)"
        }

        fun disableVertexAttribArray(loc: Int) {
            disabledAttribs += loc
            events += "disableAttrib($loc)"
        }

        fun setVertexAttrib2f(loc: Int, x: Float, y: Float) {
            vertexAttrib2fCalls[loc] = x to y
            events += "attrib2f($loc,$x,$y)"
        }

        fun bindAttribPointer(loc: Int, size: Int, strideBytes: Int, offsetBytes: Int) {
            attribPointerCalls += AttribPointerCall(loc, size, strideBytes, offsetBytes)
        }

        fun unbindArrayBuffer() {
            unbindArrayBufferCalls++
            events += "unbindArrayBuffer"
        }

        fun unbindElementArrayBuffer() {
            unbindElementArrayBufferCalls++
            events += "unbindElementArrayBuffer"
        }

        fun disableBlend() {
            blendEnabled = false
            events += "disableBlend"
        }

        fun enableCullFace() {
            cullFaceEnabled = true
            events += "enableCullFace"
        }
    }

    private fun extractStandaloneUniformTypes(shader: GlesShaderPair): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val pattern = Regex("""^\s*uniform\s+(?:(?:lowp|mediump|highp|HIGHP)\s+)?(\w+)\s+(\w+)\s*;""")
        for (source in listOf(shader.vertexSource, shader.fragmentSource)) {
            for (line in source.lineSequence()) {
                val match = pattern.find(line) ?: continue
                result[match.groupValues[2]] = match.groupValues[1]
            }
        }
        return result
    }

    private fun runWithSink(
        sink: RecordingStateSink,
        usesFrameUbo: Boolean,
        viewProj: FloatArray = FloatArray(16) { (it + 1).toFloat() },
        whiteTextureId: Int = 55,
        linearOutput: Boolean = false,
        unbindElementArrayBuffer: Boolean = true,
        draw: (locPos: Int, locCol: Int, locUv: Int) -> Unit = { locPos, locCol, locUv ->
            sink.events += "draw($locPos,$locCol,$locUv)"
            GlesParticleOverlayDrawState.bindVertexAttribs(
                locPos = locPos,
                locCol = locCol,
                locUv = locUv,
                bindAttribPointer = sink::bindAttribPointer,
            )
        },
    ) {
        GlesParticleOverlayDrawState.withDrawState(
            usesFrameUbo = usesFrameUbo,
            viewProj = viewProj,
            whiteTextureId = whiteTextureId,
            linearOutput = linearOutput,
            unbindElementArrayBuffer = unbindElementArrayBuffer,
            enableBlend = sink::enableBlend,
            setBlendFunc = sink::setBlendFunc,
            setDepthMask = sink::setDepthMask,
            disableCullFace = sink::disableCullFace,
            useProgram = sink::useProgram,
            uniformLocation = sink::uniformLocation,
            attribLocation = sink::attribLocation,
            uploadMat4 = sink::uploadMat4,
            uploadFloat = sink::uploadFloat,
            uploadInt = sink::uploadInt,
            bindTextureUnit0 = sink::bindTextureUnit0,
            enableVertexAttribArray = sink::enableVertexAttribArray,
            disableVertexAttribArray = sink::disableVertexAttribArray,
            setVertexAttrib2f = sink::setVertexAttrib2f,
            unbindArrayBuffer = sink::unbindArrayBuffer,
            unbindElementArrayBufferOp = sink::unbindElementArrayBuffer,
            disableBlend = sink::disableBlend,
            enableCullFace = sink::enableCullFace,
            draw = draw,
        )
    }

    @Test
    fun `es2 binds standalone viewProj and bloomStrength, whiteTextureId, particle params, and restores GL_CULL_FACE`() {
        val shader = GlesEnvironmentShaders.particleShader(isEs3 = false)
        val declared = extractStandaloneUniformTypes(shader)
        val locations = declared.keys.withIndex().associate { (i, name) -> name to (i + 1) }
        val viewProj = FloatArray(16) { (it + 2).toFloat() }
        val sink = RecordingStateSink(locations)

        var blendDuringDraw = false
        var cullFaceDuringDraw = true
        var depthMaskDuringDraw = true

        runWithSink(
            sink = sink,
            usesFrameUbo = false,
            viewProj = viewProj,
            whiteTextureId = 77,
            linearOutput = true,
            unbindElementArrayBuffer = true,
        ) { locPos, locCol, locUv ->
            blendDuringDraw = sink.blendEnabled
            cullFaceDuringDraw = sink.cullFaceEnabled
            depthMaskDuringDraw = sink.depthMaskEnabled
            GlesParticleOverlayDrawState.bindVertexAttribs(
                locPos = locPos,
                locCol = locCol,
                locUv = locUv,
                bindAttribPointer = sink::bindAttribPointer,
            )
        }

        assertTrue("GL_BLEND must be enabled during draw", blendDuringDraw)
        assertFalse("GL_CULL_FACE must be disabled during draw", cullFaceDuringDraw)
        assertFalse("glDepthMask must be false during draw", depthMaskDuringDraw)

        assertArrayEquals(viewProj, sink.mat4Uploads["uViewProj"], 0f)
        assertEquals(0f, sink.floatUploads["uBloomStrength"])
        assertEquals(listOf(77), sink.boundTextures)
        assertEquals(0, sink.intUploads["uTex"])
        assertEquals(0f, sink.floatUploads["uTexFlipY"])
        assertEquals(GlesEnvironmentPasses.PARTICLE_FOG_MODE_DISABLED, sink.floatUploads["uParticleFogMode"])
        assertNull("ES 2.0 particleShader has no uLinearOutput", sink.floatUploads["uLinearOutput"])
        assertNull("ES 2.0 particleShader has no uUseSceneDepth", sink.floatUploads["uUseSceneDepth"])

        assertEquals(listOf(1, 2, 3), sink.enabledAttribs)
        assertEquals(0f to 1f, sink.vertexAttrib2fCalls[4])
        assertEquals(
            listOf(
                AttribPointerCall(location = 1, size = 3, strideBytes = 36, offsetBytes = 0),
                AttribPointerCall(location = 2, size = 4, strideBytes = 36, offsetBytes = 12),
                AttribPointerCall(location = 3, size = 2, strideBytes = 36, offsetBytes = 28),
            ),
            sink.attribPointerCalls,
        )

        // Teardown restored all state including GL_CULL_FACE and both buffers.
        assertEquals(listOf(4, 1, 2, 3), sink.disabledAttribs)
        assertEquals(1, sink.unbindArrayBufferCalls)
        assertEquals(1, sink.unbindElementArrayBufferCalls)
        assertTrue("glDepthMask(true) must be restored", sink.depthMaskEnabled)
        assertFalse("GL_BLEND must be disabled on teardown", sink.blendEnabled)
        assertTrue("GL_CULL_FACE must be re-enabled on teardown", sink.cullFaceEnabled)
    }

    @Test
    fun `es3 gates uViewProj and uBloomStrength behind usesFrameUbo while setting linearOutput and sceneDepth`() {
        val shader = GlesEnvironmentShaders.particleShader(isEs3 = true)
        val declared = extractStandaloneUniformTypes(shader)
        val locations = declared.keys.withIndex().associate { (i, name) -> name to (i + 1) }

        for (linearOutput in listOf(false, true)) {
            val sink = RecordingStateSink(locations)
            runWithSink(
                sink = sink,
                usesFrameUbo = true,
                whiteTextureId = 91,
                linearOutput = linearOutput,
                unbindElementArrayBuffer = false,
            )

            assertFalse("uViewProj must not be queried when usesFrameUbo=true", "uViewProj" in sink.queriedUniforms)
            assertFalse("uBloomStrength must not be queried when usesFrameUbo=true", "uBloomStrength" in sink.queriedUniforms)
            assertTrue(sink.mat4Uploads.isEmpty())
            assertNull(sink.floatUploads["uBloomStrength"])

            assertEquals(listOf(91), sink.boundTextures)
            assertEquals(0, sink.intUploads["uTex"])
            assertEquals(0f, sink.floatUploads["uTexFlipY"])
            assertEquals(if (linearOutput) 1f else 0f, sink.floatUploads["uLinearOutput"])
            assertEquals(0f, sink.floatUploads["uUseSceneDepth"])
            assertEquals(GlesEnvironmentPasses.PARTICLE_FOG_MODE_DISABLED, sink.floatUploads["uParticleFogMode"])

            assertEquals(1, sink.unbindArrayBufferCalls)
            assertEquals(0, sink.unbindElementArrayBufferCalls)
            assertTrue(sink.cullFaceEnabled)
            assertTrue(sink.depthMaskEnabled)
            assertFalse(sink.blendEnabled)
        }
    }

    @Test
    fun `all uploaded uniforms match GLSL declarations and types in particleShader for ES2 and ES3`() {
        val configs = listOf(
            Triple(false, GlesShaderProfile.STANDARD, false),
            Triple(true, GlesShaderProfile.STANDARD, true),
            Triple(true, GlesShaderProfile.CONSTRAINED, true),
        )
        for ((isEs3, profile, usesFrameUbo) in configs) {
            val shader = GlesEnvironmentShaders.particleShader(isEs3 = isEs3, profile = profile)
            val declared = extractStandaloneUniformTypes(shader)
            val locations = declared.keys.withIndex().associate { (i, name) -> name to (i + 1) }
            val sink = RecordingStateSink(locations)

            runWithSink(sink = sink, usesFrameUbo = usesFrameUbo, linearOutput = true)

            for (name in sink.mat4Uploads.keys) {
                assertEquals("mat4 mismatch for $name (isEs3=$isEs3, profile=$profile)", "mat4", declared[name])
            }
            for (name in sink.floatUploads.keys) {
                assertEquals("float mismatch for $name (isEs3=$isEs3, profile=$profile)", "float", declared[name])
            }
            for (name in sink.intUploads.keys) {
                assertEquals("sampler2D mismatch for $name (isEs3=$isEs3, profile=$profile)", "sampler2D", declared[name])
            }
            assertNotNull("uTex must be bound", sink.intUploads["uTex"])
            assertNotNull("uTexFlipY must be reset", sink.floatUploads["uTexFlipY"])
            assertNotNull("uParticleFogMode must be set", sink.floatUploads["uParticleFogMode"])
            if (isEs3) {
                assertNotNull("uLinearOutput must be uploaded on ES 3.0", sink.floatUploads["uLinearOutput"])
                assertNotNull("uUseSceneDepth must be reset on ES 3.0", sink.floatUploads["uUseSceneDepth"])
            }
        }
    }

    @Test
    fun `missing attribute and uniform locations are skipped safely`() {
        val sink = RecordingStateSink(
            availableUniforms = emptyMap(),
            availableAttribs = mapOf("aPosition" to 5),
        )

        runWithSink(
            sink = sink,
            usesFrameUbo = false,
            unbindElementArrayBuffer = false,
        )

        assertTrue(sink.mat4Uploads.isEmpty())
        assertTrue(sink.floatUploads.isEmpty())
        assertTrue(sink.intUploads.isEmpty())
        assertEquals(listOf(5), sink.enabledAttribs)
        assertEquals(listOf(5), sink.disabledAttribs)
        assertTrue(sink.vertexAttrib2fCalls.isEmpty())
        assertEquals(
            listOf(AttribPointerCall(location = 5, size = 3, strideBytes = 36, offsetBytes = 0)),
            sink.attribPointerCalls,
        )
        assertTrue(sink.cullFaceEnabled)
        assertTrue(sink.depthMaskEnabled)
        assertFalse(sink.blendEnabled)
    }

    @Test
    fun `finally teardown restores GL_CULL_FACE, depthMask, GL_BLEND, and buffers when draw throws`() {
        val sink = RecordingStateSink(
            availableUniforms = mapOf("uTex" to 1, "uTexFlipY" to 2, "uParticleFogMode" to 3),
        )

        try {
            runWithSink(
                sink = sink,
                usesFrameUbo = true,
                unbindElementArrayBuffer = true,
            ) { _, _, _ ->
                throw IllegalStateException("simulated draw failure")
            }
            fail("Expected simulated draw exception to propagate")
        } catch (expected: IllegalStateException) {
            assertEquals("simulated draw failure", expected.message)
        }

        assertEquals(listOf(4, 1, 2, 3), sink.disabledAttribs)
        assertEquals(1, sink.unbindArrayBufferCalls)
        assertEquals(1, sink.unbindElementArrayBufferCalls)
        assertTrue("glDepthMask(true) must be restored after exception", sink.depthMaskEnabled)
        assertFalse("GL_BLEND must be disabled after exception", sink.blendEnabled)
        assertTrue("GL_CULL_FACE must be restored after exception", sink.cullFaceEnabled)
    }
}
