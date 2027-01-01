package app.linkpoint.viewer.world.gles

import android.opengl.GLES20

/**
 * Shared OpenGL ES draw-state setup, interleaved vertex attribute pointer binding, and guaranteed
 * `finally` teardown for overlay renderers that draw with [GlesShaderProgramId.PARTICLE]
 * (`GlesParcelOverlayRenderer` and `GlesRenderMetadataOverlayRenderer`).
 *
 * Centralizes state mutations so both overlays share the same `PARTICLE` uniform/attribute contract
 * and consistently restore `GL_CULL_FACE`, `glDepthMask(true)`, and `GL_BLEND` on teardown.
 */
internal object GlesParticleOverlayDrawState {
    /** 3f position + 4f color + 2f UV = 9 floats = 36 bytes (matches `GlesShaderProgramId.PARTICLE`). */
    internal const val VERTEX_STRIDE_BYTES: Int = 9 * 4
    internal const val POSITION_COMPONENTS: Int = 3
    internal const val POSITION_OFFSET_BYTES: Int = 0
    internal const val COLOR_COMPONENTS: Int = 4
    internal const val COLOR_OFFSET_BYTES: Int = 12
    internal const val UV_COMPONENTS: Int = 2
    internal const val UV_OFFSET_BYTES: Int = 28

    /**
     * Configures `PARTICLE` overlay GL state, binds uniforms and vertex attributes, executes [draw],
     * and restores all mutated GL state in `finally` with zero per-frame object allocation.
     */
    internal inline fun withDrawState(
        program: GlesProgram,
        viewProj: FloatArray,
        whiteTextureId: Int,
        linearOutput: Boolean,
        unbindElementArrayBuffer: Boolean,
        draw: (locPos: Int, locCol: Int, locUv: Int) -> Unit,
    ) {
        withDrawState(
            usesFrameUbo = program.usesFrameUbo,
            viewProj = viewProj,
            whiteTextureId = whiteTextureId,
            linearOutput = linearOutput,
            unbindElementArrayBuffer = unbindElementArrayBuffer,
            enableBlend = { GLES20.glEnable(GLES20.GL_BLEND) },
            setBlendFunc = { GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA) },
            setDepthMask = GLES20::glDepthMask,
            disableCullFace = { GLES20.glDisable(GLES20.GL_CULL_FACE) },
            useProgram = program::use,
            uniformLocation = program::uniform,
            attribLocation = program::attrib,
            uploadMat4 = { loc, value -> GLES20.glUniformMatrix4fv(loc, 1, false, value, 0) },
            uploadFloat = GLES20::glUniform1f,
            uploadInt = GLES20::glUniform1i,
            bindTextureUnit0 = { texId ->
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            },
            enableVertexAttribArray = GLES20::glEnableVertexAttribArray,
            disableVertexAttribArray = GLES20::glDisableVertexAttribArray,
            setVertexAttrib2f = GLES20::glVertexAttrib2f,
            unbindArrayBuffer = { GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0) },
            unbindElementArrayBufferOp = { GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0) },
            disableBlend = { GLES20.glDisable(GLES20.GL_BLEND) },
            enableCullFace = { GLES20.glEnable(GLES20.GL_CULL_FACE) },
            draw = draw,
        )
    }

    /**
     * Injectable-callback implementation of [withDrawState] used directly by pure-JVM unit tests
     * and inlined into the production [GlesProgram] overload.
     */
    internal inline fun withDrawState(
        usesFrameUbo: Boolean,
        viewProj: FloatArray,
        whiteTextureId: Int,
        linearOutput: Boolean,
        unbindElementArrayBuffer: Boolean,
        enableBlend: () -> Unit,
        setBlendFunc: () -> Unit,
        setDepthMask: (Boolean) -> Unit,
        disableCullFace: () -> Unit,
        useProgram: () -> Unit,
        uniformLocation: (String) -> Int,
        attribLocation: (String) -> Int,
        uploadMat4: (location: Int, value: FloatArray) -> Unit,
        uploadFloat: (location: Int, value: Float) -> Unit,
        uploadInt: (location: Int, value: Int) -> Unit,
        bindTextureUnit0: (textureId: Int) -> Unit,
        enableVertexAttribArray: (location: Int) -> Unit,
        disableVertexAttribArray: (location: Int) -> Unit,
        setVertexAttrib2f: (location: Int, x: Float, y: Float) -> Unit,
        unbindArrayBuffer: () -> Unit,
        unbindElementArrayBufferOp: () -> Unit,
        disableBlend: () -> Unit,
        enableCullFace: () -> Unit,
        draw: (locPos: Int, locCol: Int, locUv: Int) -> Unit,
    ) {
        var locPos = -1
        var locCol = -1
        var locUv = -1
        enableBlend()
        setBlendFunc()
        setDepthMask(false)
        disableCullFace()
        try {
            useProgram()
            if (!usesFrameUbo) {
                val vpLoc = uniformLocation("uViewProj")
                if (vpLoc >= 0) uploadMat4(vpLoc, viewProj)
                val bloomLoc = uniformLocation("uBloomStrength")
                if (bloomLoc >= 0) uploadFloat(bloomLoc, 0f)
            }
            bindTextureUnit0(whiteTextureId)
            val texLoc = uniformLocation("uTex")
            if (texLoc >= 0) uploadInt(texLoc, 0)
            val flipLoc = uniformLocation("uTexFlipY")
            if (flipLoc >= 0) uploadFloat(flipLoc, 0f)
            val linearOutLoc = uniformLocation("uLinearOutput")
            if (linearOutLoc >= 0) uploadFloat(linearOutLoc, if (linearOutput) 1f else 0f)
            val useSceneDepthLoc = uniformLocation("uUseSceneDepth")
            if (useSceneDepthLoc >= 0) uploadFloat(useSceneDepthLoc, 0f)
            val fogModeLoc = uniformLocation("uParticleFogMode")
            if (fogModeLoc >= 0) uploadFloat(fogModeLoc, GlesEnvironmentPasses.PARTICLE_FOG_MODE_DISABLED)

            val resolvedPos = attribLocation("aPosition")
            if (resolvedPos >= 0) {
                enableVertexAttribArray(resolvedPos)
                locPos = resolvedPos
            }
            val resolvedCol = attribLocation("aColor")
            if (resolvedCol >= 0) {
                enableVertexAttribArray(resolvedCol)
                locCol = resolvedCol
            }
            val resolvedUv = attribLocation("aUv")
            if (resolvedUv >= 0) {
                enableVertexAttribArray(resolvedUv)
                locUv = resolvedUv
            }
            val locParams = attribLocation("aParticleParams")
            if (locParams >= 0) {
                disableVertexAttribArray(locParams)
                setVertexAttrib2f(locParams, 0f, 1f)
            }

            draw(locPos, locCol, locUv)
        } finally {
            if (locPos >= 0) disableVertexAttribArray(locPos)
            if (locCol >= 0) disableVertexAttribArray(locCol)
            if (locUv >= 0) disableVertexAttribArray(locUv)
            unbindArrayBuffer()
            if (unbindElementArrayBuffer) unbindElementArrayBufferOp()
            setDepthMask(true)
            disableBlend()
            enableCullFace()
        }
    }

    /**
     * Binds the 36-byte interleaved vertex attribute pointers (`aPosition`, `aColor`, `aUv`) for
     * the currently bound `GL_ARRAY_BUFFER` without per-frame object allocation.
     */
    internal fun bindVertexAttribs(
        locPos: Int,
        locCol: Int,
        locUv: Int,
    ) {
        bindVertexAttribs(
            locPos = locPos,
            locCol = locCol,
            locUv = locUv,
        ) { location, size, strideBytes, offsetBytes ->
            GLES20.glVertexAttribPointer(location, size, GLES20.GL_FLOAT, false, strideBytes, offsetBytes)
        }
    }

    /**
     * Injectable-callback overload of [bindVertexAttribs] for pure-JVM unit tests.
     */
    internal inline fun bindVertexAttribs(
        locPos: Int,
        locCol: Int,
        locUv: Int,
        bindAttribPointer: (location: Int, size: Int, strideBytes: Int, offsetBytes: Int) -> Unit,
    ) {
        if (locPos >= 0) {
            bindAttribPointer(locPos, POSITION_COMPONENTS, VERTEX_STRIDE_BYTES, POSITION_OFFSET_BYTES)
        }
        if (locCol >= 0) {
            bindAttribPointer(locCol, COLOR_COMPONENTS, VERTEX_STRIDE_BYTES, COLOR_OFFSET_BYTES)
        }
        if (locUv >= 0) {
            bindAttribPointer(locUv, UV_COMPONENTS, VERTEX_STRIDE_BYTES, UV_OFFSET_BYTES)
        }
    }
}
