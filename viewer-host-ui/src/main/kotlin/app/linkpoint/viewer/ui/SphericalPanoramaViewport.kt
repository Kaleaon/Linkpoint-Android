package app.linkpoint.viewer.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.viewer.BoundedBitmapDecoder
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs

/** Decoded 360° panorama bitmap paired with its optional `GPano:PoseHeadingDegrees` horizon heading. */
data class LoadedSphericalPanorama(
    val bitmap: Bitmap,
    val poseHeadingDegrees: Float,
)

/**
 * Bounded loader for 2:1 equirectangular panorama bitmaps from content URIs.
 *
 * Clamps decoded dimensions to [DEFAULT_MAX_TEXTURE_WIDTH] x [DEFAULT_MAX_TEXTURE_HEIGHT] via
 * [BoundedBitmapDecoder] and reads `GPano:PoseHeadingDegrees` from the leading XMP header bytes.
 */
object SphericalBitmapLoader {
    const val DEFAULT_MAX_TEXTURE_WIDTH = 4096
    const val DEFAULT_MAX_TEXTURE_HEIGHT = 2048
    const val EXPORT_MAX_WIDTH = 2048
    const val EXPORT_MAX_HEIGHT = 1024

    fun loadFromContentUri(
        context: Context,
        contentUri: String,
        maxWidthPx: Int = DEFAULT_MAX_TEXTURE_WIDTH,
        maxHeightPx: Int = DEFAULT_MAX_TEXTURE_HEIGHT,
    ): LoadedSphericalPanorama? {
        if (contentUri.isBlank()) return null
        val uri: Uri = runCatching { contentUri.toUri() }.getOrNull() ?: return null
        val resolver = context.contentResolver
        val heading = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                val header = ByteArray(131_072)
                var total = 0
                while (total < header.size) {
                    val read = stream.read(header, total, header.size - total)
                    if (read <= 0) break
                    total += read
                }
                if (total > 0) {
                    SphericalMath.extractGpanoPoseHeadingDegrees(header.copyOf(total))
                } else {
                    null
                }
            }
        }.getOrNull() ?: 0f
        val bmp = BoundedBitmapDecoder.decodeUri(
            contentResolver = resolver,
            uri = uri,
            maxWidthPx = maxWidthPx,
            maxHeightPx = maxHeightPx,
        ) ?: return null
        return LoadedSphericalPanorama(
            bitmap = bmp,
            poseHeadingDegrees = SphericalMath.normalizeYawDegrees(heading),
        )
    }

    /** Returns a copy scaled to fit within [maxDim] if either dimension exceeds the GPU texture cap. */
    fun clampBitmapForTexture(
        source: Bitmap,
        maxWidthPx: Int = DEFAULT_MAX_TEXTURE_WIDTH,
        maxHeightPx: Int = DEFAULT_MAX_TEXTURE_HEIGHT,
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
        if (source.width <= maxWidthPx && source.height <= maxHeightPx) return source
        val scale = minOf(
            maxWidthPx.toFloat() / source.width.toFloat(),
            maxHeightPx.toFloat() / source.height.toFloat(),
        )
        val targetW = (source.width * scale).toInt().coerceAtLeast(2)
        val targetH = (source.height * scale).toInt().coerceAtLeast(2)
        return source.scale(targetW, targetH, filter = true)
    }
}

/**
 * OpenGL ES 3.0 renderer displaying a 2:1 equirectangular panorama mapped onto an inward-facing
 * unit sphere with perspective FOV (`45°–110°`) and yaw/pitch camera orientation.
 */
class SphericalPanoramaRenderer : GLSurfaceView.Renderer {
    private val lock = Any()
    private var pendingBitmap: Bitmap? = null
    private var textureDirty = false
    private var yawDeg = 0f
    private var pitchDeg = 0f
    private var fovDeg = SphericalMath.DEFAULT_FOV_DEG
    private var viewportWidth = 1
    private var viewportHeight = 1
    private var maxGpuTextureSize = SphericalBitmapLoader.DEFAULT_MAX_TEXTURE_WIDTH

    private var programId = 0
    private var textureId = 0
    private var uMvpLocation = -1
    private var uTexLocation = -1
    private var aPosLocation = -1
    private var aUvLocation = -1

    private val mesh = SphericalMath.buildInwardSphereMesh(stacks = 32, slices = 64)
    private val posBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(mesh.positions.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(mesh.positions)
            val _ = position(0)
        }
    private val uvBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(mesh.texCoords.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(mesh.texCoords)
            val _ = position(0)
        }
    private val indexBuffer: ShortBuffer = ByteBuffer
        .allocateDirect(mesh.indices.size * 2)
        .order(ByteOrder.nativeOrder())
        .asShortBuffer()
        .apply {
            put(mesh.indices)
            val _ = position(0)
        }

    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val released = AtomicBoolean(false)

    fun setBitmap(bitmap: Bitmap?) {
        synchronized(lock) {
            if (pendingBitmap !== bitmap) {
                pendingBitmap = bitmap
                textureDirty = true
            }
        }
    }

    fun updateCamera(yawDeg: Float, pitchDeg: Float, fovDeg: Float) {
        synchronized(lock) {
            this.yawDeg = SphericalMath.normalizeYawDegrees(yawDeg)
            this.pitchDeg = SphericalMath.clampPitchDegrees(pitchDeg)
            this.fovDeg = SphericalMath.clampFovDegrees(fovDeg)
        }
    }

    fun releaseGlResources() {
        released.set(true)
        synchronized(lock) {
            pendingBitmap = null
            textureDirty = false
        }
        if (textureId != 0) {
            val arr = intArrayOf(textureId)
            GLES30.glDeleteTextures(1, arr, 0)
            textureId = 0
        }
        if (programId != 0) {
            GLES30.glDeleteProgram(programId)
            programId = 0
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        released.set(false)
        GLES30.glClearColor(0.043f, 0.055f, 0.082f, 1f)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        val maxTex = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maxTex, 0)
        if (maxTex[0] > 0) {
            maxGpuTextureSize = minOf(maxTex[0], SphericalBitmapLoader.DEFAULT_MAX_TEXTURE_WIDTH)
        }

        val vs = compileShader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        programId = GLES30.glCreateProgram()
        GLES30.glAttachShader(programId, vs)
        GLES30.glAttachShader(programId, fs)
        GLES30.glLinkProgram(programId)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)

        uMvpLocation = GLES30.glGetUniformLocation(programId, "uMvp")
        uTexLocation = GLES30.glGetUniformLocation(programId, "uTex")
        aPosLocation = GLES30.glGetAttribLocation(programId, "aPos")
        aUvLocation = GLES30.glGetAttribLocation(programId, "aUv")

        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        textureId = textures[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        synchronized(lock) {
            if (pendingBitmap != null) {
                textureDirty = true
            }
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (released.get() || programId == 0) return
        val curYaw: Float
        val curPitch: Float
        val curFov: Float
        val uploadBmp: Bitmap?
        synchronized(lock) {
            curYaw = yawDeg
            curPitch = pitchDeg
            curFov = fovDeg
            uploadBmp = if (textureDirty) {
                textureDirty = false
                pendingBitmap
            } else {
                null
            }
        }

        if (uploadBmp != null && !uploadBmp.isRecycled && textureId != 0) {
            val bounded = SphericalBitmapLoader.clampBitmapForTexture(
                source = uploadBmp,
                maxWidthPx = maxGpuTextureSize,
                maxHeightPx = minOf(maxGpuTextureSize, SphericalBitmapLoader.DEFAULT_MAX_TEXTURE_HEIGHT),
            )
            try {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bounded, 0)
            } finally {
                if (bounded !== uploadBmp && !bounded.isRecycled) {
                    bounded.recycle()
                }
            }
        }

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val aspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        Matrix.perspectiveM(projMatrix, 0, curFov, aspect, 0.05f, 10f)
        Matrix.setIdentityM(viewMatrix, 0)
        // Rotate world by -pitch around X, then -yaw around Y to match SphericalMath projection.
        Matrix.rotateM(viewMatrix, 0, -curPitch, 1f, 0f, 0f)
        Matrix.rotateM(viewMatrix, 0, curYaw, 0f, 1f, 0f)
        Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        GLES30.glUseProgram(programId)
        GLES30.glUniformMatrix4fv(uMvpLocation, 1, false, mvpMatrix, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
        GLES30.glUniform1i(uTexLocation, 0)

        GLES30.glEnableVertexAttribArray(aPosLocation)
        GLES30.glVertexAttribPointer(aPosLocation, 3, GLES30.GL_FLOAT, false, 0, posBuffer)
        GLES30.glEnableVertexAttribArray(aUvLocation)
        GLES30.glVertexAttribPointer(aUvLocation, 2, GLES30.GL_FLOAT, false, 0, uvBuffer)

        GLES30.glDrawElements(GLES30.GL_TRIANGLES, mesh.indices.size, GLES30.GL_UNSIGNED_SHORT, indexBuffer)

        GLES30.glDisableVertexAttribArray(aPosLocation)
        GLES30.glDisableVertexAttribArray(aUvLocation)
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        return shader
    }

    companion object {
        private const val VERTEX_SHADER =
            """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aUv;
uniform mat4 uMvp;
out vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""
        private const val FRAGMENT_SHADER =
            """#version 300 es
precision mediump float;
uniform sampler2D uTex;
in vec2 vUv;
out vec4 fragColor;
void main() {
    fragColor = texture(uTex, vUv);
}
"""
    }
}

private fun supportsOpenGlEs30(context: Context): Boolean {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
    val info = am.deviceConfigurationInfo ?: return false
    return info.reqGlEsVersion >= 0x30000
}

/**
 * Reusable interactive 360° spherical panorama viewport backed by OpenGL ES 3.0 ([GLSurfaceView])
 * with touch drag panning, pinch FOV zoom (`45°–110°`), double-tap recenter, optional tap-to-angle
 * placement callback, and lifecycle-aware [HandheldGyroViewfinderController] look-around.
 */
@Composable
fun SphericalPanoramaViewport(
    bitmap: Bitmap?,
    yawDeg: Float,
    pitchDeg: Float,
    fovDeg: Float,
    onCameraChange: (yawDeg: Float, pitchDeg: Float, fovDeg: Float) -> Unit,
    onRecenter: () -> Unit,
    modifier: Modifier = Modifier,
    gyroEnabled: Boolean = false,
    onGyroAvailabilityChange: ((Boolean) -> Unit)? = null,
    gyroRecenterSignal: Int = 0,
    onTapSphericalAngle: ((SphericalAngle) -> Unit)? = null,
    onViewportSizeChange: ((IntSize) -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cs = MaterialTheme.colorScheme
    val useGl = remember(context) { supportsOpenGlEs30(context) }

    val currentYaw by rememberUpdatedState(yawDeg)
    val currentPitch by rememberUpdatedState(pitchDeg)
    val currentFov by rememberUpdatedState(fovDeg)
    val currentOnCameraChange by rememberUpdatedState(onCameraChange)
    val currentOnRecenter by rememberUpdatedState(onRecenter)
    val currentOnTapSpherical by rememberUpdatedState(onTapSphericalAngle)

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var isResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }

    val gyroController = remember(context) {
        HandheldGyroViewfinderController(context)
    }
    LaunchedEffect(gyroController.hasSensor) {
        onGyroAvailabilityChange?.invoke(gyroController.hasSensor)
    }

    var lastGyroYawDeg by remember { mutableStateOf(0f) }
    var lastGyroPitchDeg by remember { mutableStateOf(0f) }

    LaunchedEffect(gyroController) {
        gyroController.onCameraDelta = { delta, _ ->
            val radToDeg = (180.0 / PI).toFloat()
            val newGyroYaw = -delta.deltaYawRad * radToDeg
            val newGyroPitch = delta.deltaPitchRad * radToDeg
            val dyaw = newGyroYaw - lastGyroYawDeg
            val dpitch = newGyroPitch - lastGyroPitchDeg
            lastGyroYawDeg = newGyroYaw
            lastGyroPitchDeg = newGyroPitch
            if (abs(dyaw) > 0.001f || abs(dpitch) > 0.001f) {
                currentOnCameraChange(
                    SphericalMath.normalizeYawDegrees(currentYaw + dyaw),
                    SphericalMath.clampPitchDegrees(currentPitch + dpitch),
                    currentFov,
                )
            }
        }
    }

    LaunchedEffect(gyroEnabled, isResumed) {
        gyroController.setEnabled(gyroEnabled)
        if (gyroEnabled && isResumed) {
            lastGyroYawDeg = 0f
            lastGyroPitchDeg = 0f
        }
        gyroController.syncTracking(canTrack = isResumed && gyroEnabled)
    }

    LaunchedEffect(gyroRecenterSignal) {
        if (gyroRecenterSignal > 0) {
            lastGyroYawDeg = 0f
            lastGyroPitchDeg = 0f
            gyroController.recenter()
        }
    }

    val renderer = remember { SphericalPanoramaRenderer() }
    var glSurfaceViewRef by remember { mutableStateOf<GLSurfaceView?>(null) }

    DisposableEffect(lifecycleOwner, glSurfaceViewRef, gyroController) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    glSurfaceViewRef?.onResume()
                }

                Lifecycle.Event.ON_PAUSE -> {
                    isResumed = false
                    gyroController.stopTracking()
                    glSurfaceViewRef?.onPause()
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            gyroController.onCameraDelta = null
            gyroController.stopTracking()
            glSurfaceViewRef?.let { view ->
                view.queueEvent { renderer.releaseGlResources() }
                view.onPause()
            }
        }
    }

    LaunchedEffect(bitmap, yawDeg, pitchDeg, fovDeg, glSurfaceViewRef) {
        renderer.setBitmap(bitmap)
        renderer.updateCamera(yawDeg, pitchDeg, fovDeg)
        glSurfaceViewRef?.requestRender()
    }

    Box(
        modifier = modifier
            .background(cs.surfaceContainerLowest)
            .onSizeChanged { size ->
                viewportSize = size
                onViewportSizeChange?.invoke(size)
            }
            .pointerInput(Unit) {
                // ui-audio-quiet: 360° spherical viewport surface tap delegates recenter and hotspot placement to caller
                detectTapGestures(
                    onDoubleTap = {
                        lastGyroYawDeg = 0f
                        lastGyroPitchDeg = 0f
                        gyroController.recenter()
                        currentOnRecenter()
                    },
                    onTap = { offset: Offset ->
                        val tapCb = currentOnTapSpherical ?: return@detectTapGestures
                        if (viewportSize.width > 0 && viewportSize.height > 0) {
                            val normX = offset.x / viewportSize.width.toFloat()
                            val normY = offset.y / viewportSize.height.toFloat()
                            val aspect = viewportSize.width.toFloat() / viewportSize.height.toFloat()
                            val angle = SphericalMath.unprojectViewportToSpherical(
                                normX = normX,
                                normY = normY,
                                cameraYawDeg = currentYaw,
                                cameraPitchDeg = currentPitch,
                                fovDeg = currentFov,
                                aspectRatio = aspect,
                            )
                            tapCb(angle)
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val _ = awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val hasTransform = abs(zoomChange - 1f) > 0.002f ||
                            abs(panChange.x) > 0.5f ||
                            abs(panChange.y) > 0.5f
                        if (hasTransform) {
                            val nextFov = if (abs(zoomChange - 1f) > 0.002f) {
                                SphericalMath.clampFovDegrees(currentFov / zoomChange)
                            } else {
                                currentFov
                            }
                            val degPerPx = (nextFov / viewportSize.height.coerceAtLeast(360).toFloat()) * 1.15f
                            val nextYaw = SphericalMath.normalizeYawDegrees(currentYaw - panChange.x * degPerPx)
                            val nextPitch = SphericalMath.clampPitchDegrees(currentPitch + panChange.y * degPerPx)
                            currentOnCameraChange(nextYaw, nextPitch, nextFov)
                            event.changes.forEach { change ->
                                if (change.pressed) change.consume()
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        if (useGl) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    GLSurfaceView(ctx).apply {
                        setEGLContextClientVersion(3)
                        setRenderer(renderer)
                        renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                        glSurfaceViewRef = this
                        if (isResumed) {
                            onResume()
                        }
                    }
                },
                update = { view ->
                    renderer.setBitmap(bitmap)
                    renderer.updateCamera(yawDeg, pitchDeg, fovDeg)
                    view.requestRender()
                },
            )
        } else {
            val validBitmap = bitmap?.takeUnless { it.isRecycled }
            if (validBitmap != null) {
                val imageBitmap = remember(validBitmap) { validBitmap.asImageBitmap() }
                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
