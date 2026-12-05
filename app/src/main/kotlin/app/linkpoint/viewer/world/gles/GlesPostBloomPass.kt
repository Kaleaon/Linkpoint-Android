package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.env.AuroraAtmosphereFrame
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Full-screen post-processing & crepuscular god-rays pass for Linkpoint's OpenGL ES renderer.
 *
 * - On **GLES 3.0** (when bloom is active and Battery Saver is off), renders the 3D world into an
 *   offscreen color+depth FBO, extracts bright highlights into a half-resolution ping-pong FBO pair,
 *   applies separable blur, and composites with ACES filmic tone mapping onto the default framebuffer.
 * - On **GLES 2.0**, Battery Saver mode, or if any GPU rejects the FBO attachment, gracefully skips
 *   offscreen FBO allocation and lets the forward shaders apply direct ACES tone mapping + analytic glow.
 * - Also drives the additive **Sun & Moon God Rays** screen-space scattering overlay on both ES 3.0 & ES 2.0.
 */
internal class GlesPostBloomPass(private val isEs3: Boolean) {
    private var quadVbo = 0
    private var sceneFbo = 0
    private var sceneColorTex = 0
    private var sceneDepthRb = 0
    private var bloomFboA = 0
    private var bloomTexA = 0
    private var bloomFboB = 0
    private var bloomTexB = 0
    private var fboWidth = 0
    private var fboHeight = 0
    private var fboBroken = false
    private var activeOffscreen = false

    val isOffscreenActive: Boolean get() = activeOffscreen

    fun initGpuResources() {
        if (quadVbo != 0) return
        // Fullscreen quad: pos2f (clip -1..1) + uv2f (0..1)
        val verts = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f,
        )
        val buf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder())
        buf.asFloatBuffer().put(verts)
        buf.position(0)
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        quadVbo = ids[0]
        if (quadVbo != 0) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, verts.size * 4, buf, GLES20.GL_STATIC_DRAW)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }
    }

    /**
     * Prepare the render target for the 3D world pass.
     * Returns `true` when rendering into the offscreen ES 3.0 bloom FBO, or `false` when rendering
     * directly into the default surface framebuffer.
     */
    fun beginScenePass(width: Int, height: Int, wantBloomFbo: Boolean): Boolean {
        activeOffscreen = false
        if (!isEs3 || !wantBloomFbo || fboBroken || width < 16 || height < 16 || quadVbo == 0) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return false
        }
        if (width != fboWidth || height != fboHeight || sceneFbo == 0) {
            if (!allocateFbos(width, height)) {
                destroyFbos()
                fboBroken = true
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                return false
            }
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
        activeOffscreen = true
        return true
    }

    /**
     * Draw additive crepuscular sun & moon god rays over the rendered 3D world (works on both
     * ES 3.0 offscreen FBO and ES 2.0 default framebuffer).
     */
    fun drawGodRays(
        program: GlesProgram?,
        frame: AuroraAtmosphereFrame,
        timeSeconds: Float,
        aspect: Float,
    ) {
        if (program == null || quadVbo == 0 || frame.godRaysStrength <= 0.004f) return
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)

        program.use()
        GLES20.glUniform2f(program.uniform("uSunScreenPos"), frame.sunScreenU, frame.sunScreenV)
        GLES20.glUniform3fv(program.uniform("uRayColor"), 1, frame.godRaysColor, 0)
        GLES20.glUniform1f(program.uniform("uRayStrength"), frame.godRaysStrength)
        GLES20.glUniform1f(program.uniform("uTime"), timeSeconds)
        GLES20.glUniform1f(program.uniform("uAspect"), aspect.coerceIn(0.35f, 4.0f))

        drawQuad(program)

        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    /**
     * Finish the offscreen ES 3.0 scene pass, run half-resolution bright-extract + separable blur,
     * and composite the bloomed & ACES filmic tone-mapped result to the default framebuffer (`0`).
     */
    fun finishAndComposite(
        program: GlesProgram?,
        viewportWidth: Int,
        viewportHeight: Int,
        frame: AuroraAtmosphereFrame,
    ) {
        if (!activeOffscreen) return
        activeOffscreen = false
        if (program == null || quadVbo == 0 || sceneColorTex == 0) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return
        }
        val halfW = (fboWidth / 2).coerceAtLeast(1)
        val halfH = (fboHeight / 2).coerceAtLeast(1)

        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        program.use()

        val uScene = program.uniform("uSceneTex")
        val uBloom = program.uniform("uBloomTex")
        val uTexel = program.uniform("uTexelSize")
        val uMode = program.uniform("uPassMode")
        val uThresh = program.uniform("uBloomThreshold")
        val uStrength = program.uniform("uBloomStrength")
        val uExp = program.uniform("uExposure")

        GLES20.glUniform1f(uThresh, frame.bloomThreshold)
        GLES20.glUniform1f(uStrength, frame.bloomStrength)
        GLES20.glUniform1f(uExp, frame.exposure)

        // Pass 0: Bright-pass extract + downsample (sceneColorTex -> bloomFboA)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFboA)
        GLES20.glViewport(0, 0, halfW, halfH)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
        GLES20.glUniform1i(uScene, 0)
        GLES20.glUniform1i(uBloom, 0)
        GLES20.glUniform2f(uTexel, 1f / fboWidth.coerceAtLeast(1), 1f / fboHeight.coerceAtLeast(1))
        GLES20.glUniform1i(uMode, 0)
        drawQuad(program)

        // Pass 1: Horizontal separable blur (bloomTexA -> bloomFboB)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFboB)
        GLES20.glViewport(0, 0, halfW, halfH)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bloomTexA)
        GLES20.glUniform2f(uTexel, 1.5f / halfW, 0f)
        GLES20.glUniform1i(uMode, 1)
        drawQuad(program)

        // Pass 2: Vertical separable blur (bloomTexB -> bloomFboA)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFboA)
        GLES20.glViewport(0, 0, halfW, halfH)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bloomTexB)
        GLES20.glUniform2f(uTexel, 0f, 1.5f / halfH)
        GLES20.glUniform1i(uMode, 1)
        drawQuad(program)

        // Pass 3: Final composite + ACES filmic tone mapping onto default framebuffer (0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, viewportWidth.coerceAtLeast(1), viewportHeight.coerceAtLeast(1))
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sceneColorTex)
        GLES20.glUniform1i(uScene, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bloomTexA)
        GLES20.glUniform1i(uBloom, 1)
        GLES20.glUniform2f(uTexel, 1f / viewportWidth.coerceAtLeast(1), 1f / viewportHeight.coerceAtLeast(1))
        GLES20.glUniform1i(uMode, 2)
        drawQuad(program)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun drawQuad(program: GlesProgram) {
        val locPos = program.attrib("aPosition")
        val locUv = program.attrib("aUv")
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
        if (locPos >= 0) {
            GLES20.glEnableVertexAttribArray(locPos)
            GLES20.glVertexAttribPointer(locPos, 2, GLES20.GL_FLOAT, false, 16, 0)
        }
        if (locUv >= 0) {
            GLES20.glEnableVertexAttribArray(locUv)
            GLES20.glVertexAttribPointer(locUv, 2, GLES20.GL_FLOAT, false, 16, 8)
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        if (locPos >= 0) GLES20.glDisableVertexAttribArray(locPos)
        if (locUv >= 0) GLES20.glDisableVertexAttribArray(locUv)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun allocateFbos(width: Int, height: Int): Boolean {
        destroyFbos()
        val halfW = (width / 2).coerceAtLeast(1)
        val halfH = (height / 2).coerceAtLeast(1)

        sceneColorTex = createColorTexture(width, height)
        if (sceneColorTex == 0) return false
        val rbs = IntArray(1)
        GLES20.glGenRenderbuffers(1, rbs, 0)
        sceneDepthRb = rbs[0]
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, sceneDepthRb)
        GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, width, height)
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0)

        val fbos = IntArray(3)
        GLES20.glGenFramebuffers(3, fbos, 0)
        sceneFbo = fbos[0]
        bloomFboA = fbos[1]
        bloomFboB = fbos[2]

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, sceneColorTex, 0)
        GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, sceneDepthRb)
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return false
        }

        bloomTexA = createColorTexture(halfW, halfH)
        bloomTexB = createColorTexture(halfW, halfH)
        if (bloomTexA == 0 || bloomTexB == 0) return false

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFboA)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, bloomTexA, 0)
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return false
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomFboB)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, bloomTexB, 0)
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            return false
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        fboWidth = width
        fboHeight = height
        return true
    }

    private fun createColorTexture(width: Int, height: Int): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val tex = ids[0]
        if (tex == 0) return 0
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return tex
    }

    private fun destroyFbos() {
        val fbos = intArrayOf(sceneFbo, bloomFboA, bloomFboB).filter { it != 0 }.toIntArray()
        if (fbos.isNotEmpty()) GLES20.glDeleteFramebuffers(fbos.size, fbos, 0)
        val texs = intArrayOf(sceneColorTex, bloomTexA, bloomTexB).filter { it != 0 }.toIntArray()
        if (texs.isNotEmpty()) GLES20.glDeleteTextures(texs.size, texs, 0)
        if (sceneDepthRb != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(sceneDepthRb), 0)
        sceneFbo = 0; bloomFboA = 0; bloomFboB = 0
        sceneColorTex = 0; bloomTexA = 0; bloomTexB = 0
        sceneDepthRb = 0
        fboWidth = 0; fboHeight = 0
    }

    fun destroy() {
        destroyFbos()
        if (quadVbo != 0) {
            GLES20.glDeleteBuffers(1, intArrayOf(quadVbo), 0)
            quadVbo = 0
        }
    }
}
