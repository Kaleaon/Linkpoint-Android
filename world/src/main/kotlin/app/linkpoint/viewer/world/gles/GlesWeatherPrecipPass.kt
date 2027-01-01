package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.viewer.world.WeatherRenderer
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun resolveActiveWeatherDropCount(maxDropCount: Int, capacity: Int): Int = maxDropCount.coerceIn(0, capacity.coerceAtLeast(0))

internal fun GlesEnvironmentPasses.ensureWeatherBuffers(): Boolean {
    if (weatherVbo != 0 && weatherIbo != 0) return true
    if (weatherDropCount <= 0) return false
    buildWeatherBuffers()
    return weatherVbo != 0 && weatherIbo != 0
}

internal fun GlesEnvironmentPasses.buildWeatherBuffers() {
    val existing = intArrayOf(weatherVbo, weatherIbo).filter { it != 0 }.toIntArray()
    if (existing.isNotEmpty()) {
        GLES20.glDeleteBuffers(existing.size, existing, 0)
        weatherVbo = 0
        weatherIbo = 0
    }
    val ids = IntArray(2)
    GLES20.glGenBuffers(2, ids, 0)
    if (ids[0] == 0 || ids[1] == 0) {
        val allocated = ids.filter { it != 0 }.toIntArray()
        if (allocated.isNotEmpty()) {
            GLES20.glDeleteBuffers(allocated.size, allocated, 0)
        }
        return
    }
    val vertexCount = weatherDropCount * 4
    val indexCount = weatherDropCount * 6
    val vBuf = ByteBuffer.allocateDirect(vertexCount * weatherStride).order(ByteOrder.nativeOrder())
    val fBuf = vBuf.asFloatBuffer()
    val iBuf = ByteBuffer.allocateDirect(indexCount * 2).order(ByteOrder.nativeOrder())
    val sBuf = iBuf.asShortBuffer()

    var state = 0x9E3779B9L

    fun nextRand(): Float {
        state = state * 6364136223846793005L + 1442695040888963407L
        return ((state ushr 40) and 0xFFFFFFL).toFloat() / 16777216f
    }

    val cornerU = floatArrayOf(-0.5f, 0.5f, 0.5f, -0.5f)
    val cornerV = floatArrayOf(-0.5f, -0.5f, 0.5f, 0.5f)
    for (i in 0 until weatherDropCount) {
        val sx = nextRand() - 0.5f
        val sy = nextRand() - 0.5f
        val sz = nextRand() - 0.5f
        val phase = i.toFloat() / weatherDropCount.toFloat()
        val variance = nextRand()
        for (c in 0 until 4) {
            fBuf.put(sx).put(sy).put(sz)
            fBuf.put(cornerU[c]).put(cornerV[c])
            fBuf.put(phase).put(variance)
        }
        val base = (i * 4).toShort()
        sBuf.put(base)
        sBuf.put((base + 1).toShort())
        sBuf.put((base + 2).toShort())
        sBuf.put(base)
        sBuf.put((base + 2).toShort())
        sBuf.put((base + 3).toShort())
    }
    vBuf.position(0)
    iBuf.position(0)

    weatherVbo = ids[0]
    weatherIbo = ids[1]
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, weatherVbo)
    GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vertexCount * weatherStride, vBuf, GLES20.GL_STATIC_DRAW)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, weatherIbo)
    GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, indexCount * 2, iBuf, GLES20.GL_STATIC_DRAW)
    weatherVboBytes = vertexCount.toLong() * weatherStride.toLong()
    weatherIboBytes = indexCount.toLong() * 2L
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
}

internal fun GlesEnvironmentPasses.drawWeatherPrecipImpl(
    program: GlesProgram?,
    viewProj: FloatArray,
    frame: WeatherFrame,
    cameraPos: FloatArray,
    timeSeconds: Float,
    maxDropCount: Int = weatherDropCount,
    linearOutput: Boolean = false,
    counters: GlesFrameCounters? = null,
    waterHeight: Float = Float.NEGATIVE_INFINITY,
) {
    if (program == null) return
    val activeDropCount = resolveActiveWeatherDropCount(maxDropCount, weatherDropCount)
    if (
        !WeatherRenderer.shouldDrawPrecipitation(
            frame = frame,
            cameraZ = cameraPos[2],
            enabledByFilter = true,
            effectiveDropCount = activeDropCount,
            waterHeight = waterHeight,
        )
    ) {
        return
    }
    if (!ensureWeatherBuffers()) return

    GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    GLES20.glDepthMask(false)
    GLES20.glDisable(GLES20.GL_CULL_FACE)
    GLES20.glEnable(GLES20.GL_BLEND)
    GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)

    program.use()
    GLES20.glUniformMatrix4fv(program.uniform("uViewProj"), 1, false, viewProj, 0)
    GLES20.glUniform3f(program.uniform("uCameraPos"), cameraPos[0], cameraPos[1], cameraPos[2])
    GLES20.glUniform3f(program.uniform("uVolumeSize"), frame.volumeSizeX, frame.volumeSizeY, frame.volumeSizeZ)
    GLES20.glUniform1f(program.uniform("uTime"), timeSeconds)
    GLES20.glUniform1f(program.uniform("uDensity"), frame.activeDensity)
    GLES20.glUniform1f(program.uniform("uKind"), frame.precipitationKind.shaderId)
    GLES20.glUniform1f(program.uniform("uFallSpeed"), frame.fallSpeedMetersPerSec)
    GLES20.glUniform2f(program.uniform("uWindDrift"), frame.windDriftX, frame.windDriftY)
    GLES20.glUniform2f(program.uniform("uDropSize"), frame.dropWidthMeters, frame.streakHeightMeters)
    GLES20.glUniform1f(program.uniform("uSwayAmp"), frame.swayAmplitudeMeters)
    GLES20.glUniform3f(program.uniform("uTint"), frame.tintR, frame.tintG, frame.tintB)
    GLES20.glUniform1f(program.uniform("uLightningBoost"), frame.lightningFlashIntensity)
    GLES20.glUniform1f(program.uniform("uWaterHeight"), WeatherRenderer.resolveShaderWaterHeight(waterHeight))
    val linearOutLoc = program.uniform("uLinearOutput")
    if (linearOutLoc >= 0) {
        GLES20.glUniform1f(linearOutLoc, if (linearOutput) 1f else 0f)
    }

    val locPos = program.attrib("aPosition")
    val locUv = program.attrib("aUv")
    val locSeed = program.attrib("aSeed")
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, weatherVbo)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, weatherIbo)
    if (locPos >= 0) {
        GLES20.glEnableVertexAttribArray(locPos)
        GLES20.glVertexAttribPointer(locPos, 3, GLES20.GL_FLOAT, false, weatherStride, 0)
    }
    if (locUv >= 0) {
        GLES20.glEnableVertexAttribArray(locUv)
        GLES20.glVertexAttribPointer(locUv, 2, GLES20.GL_FLOAT, false, weatherStride, 12)
    }
    if (locSeed >= 0) {
        GLES20.glEnableVertexAttribArray(locSeed)
        GLES20.glVertexAttribPointer(locSeed, 2, GLES20.GL_FLOAT, false, weatherStride, 20)
    }
    GLES20.glDrawElements(GLES20.GL_TRIANGLES, activeDropCount * 6, GLES20.GL_UNSIGNED_SHORT, 0)
    counters?.recordIndexedTriangles(activeDropCount * 6)
    if (locSeed >= 0) GLES20.glDisableVertexAttribArray(locSeed)
    if (locUv >= 0) GLES20.glDisableVertexAttribArray(locUv)
    if (locPos >= 0) GLES20.glDisableVertexAttribArray(locPos)
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)

    GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
    GLES20.glDisable(GLES20.GL_BLEND)
    GLES20.glEnable(GLES20.GL_CULL_FACE)
    GLES20.glDepthMask(true)
}
