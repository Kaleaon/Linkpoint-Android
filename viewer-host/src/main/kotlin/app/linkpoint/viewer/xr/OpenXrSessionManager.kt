package app.linkpoint.viewer.xr

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.annotation.StringRes
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.getPackageInfoCompat
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.queryIntentServicesCompat
import app.linkpoint.viewer.resolveActiveDisplayRotation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.asin
import kotlin.math.atan2

/** Typed XR runtime identity; [englishName] is the telemetry/test form. */
enum class XrRuntimeKind(
    val englishName: String,
    @param:StringRes val labelRes: Int,
) {
    CARDBOARD_STEREO_IMU("Cardboard / Stereo IMU", ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_GRAPHICS_XR_RUNTIME_CARDBOARD)),
    STEREO_HARDWARE_IMU("Stereo + Hardware IMU", ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_GRAPHICS_XR_RUNTIME_STEREO_IMU)),
    STEREO_SIDE_BY_SIDE("Stereo Side-by-Side", ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_GRAPHICS_XR_RUNTIME_STEREO_SIDE_BY_SIDE)),
    META("Meta OpenXR Runtime", ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_GRAPHICS_XR_RUNTIME_META)),
    ANDROID_XR("Android XR OpenXR Runtime", ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_GRAPHICS_XR_RUNTIME_ANDROID_XR)),
    PICO("PICO OpenXR Runtime", ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_GRAPHICS_XR_RUNTIME_PICO)),
    MONADO("Monado OpenXR Runtime", ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_GRAPHICS_XR_RUNTIME_MONADO)),
    OPENXR_PACKAGE("OpenXR", ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_GRAPHICS_XR_RUNTIME_OPENXR_PACKAGE)),
}

/** Snapshot of detected Android OpenXR runtime capabilities and live IMU head-tracking state. */
data class XrRuntimeStatus(
    val openXrDetected: Boolean = false,
    /** English runtime label for telemetry/tests; UI renders [runtimeKind] localized. */
    val runtimeName: String = XrRuntimeKind.CARDBOARD_STEREO_IMU.englishName,
    /** Typed runtime identity for localized UI rendering. */
    val runtimeKind: XrRuntimeKind = XrRuntimeKind.CARDBOARD_STEREO_IMU,
    /** Detected runtime package, set for [XrRuntimeKind.OPENXR_PACKAGE]. */
    val runtimePackage: String? = null,
    val hasRotationSensor: Boolean = false,
    val trackingActive: Boolean = false,
    val headYawDeg: Float = 0f,
    val headPitchDeg: Float = 0f,
)

/**
 * Shared low-latency Android rotation-vector sensor stream (`TYPE_GAME_ROTATION_VECTOR` with
 * fallback to `TYPE_ROTATION_VECTOR`), converting sensor readings into normalized unit [Quat]s.
 *
 * Reused by both [OpenXrSessionManager] (stereo head pose) and [HandheldGyroViewfinderController]
 * (handheld Phototools camera framing).
 */
class RotationVectorSensorStream(context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val rotationSensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    /** True when the device exposes a hardware game-rotation-vector or rotation-vector sensor. */
    val hasRotationSensor: Boolean
        get() = rotationSensor != null

    @Volatile
    private var active = false

    @Volatile
    private var onRawQuaternion: ((Quat) -> Unit)? = null

    val isActive: Boolean
        get() = active

    fun start(
        samplingPeriodUs: Int = SensorManager.SENSOR_DELAY_GAME,
        listener: (Quat) -> Unit,
    ): Boolean {
        val sm = sensorManager ?: return false
        val sensor = rotationSensor ?: return false
        onRawQuaternion = listener
        if (active) return true
        val registered = sm.registerListener(this, sensor, samplingPeriodUs)
        active = registered
        if (!registered) {
            onRawQuaternion = null
        }
        return registered
    }

    fun stop() {
        if (!active) {
            onRawQuaternion = null
            return
        }
        active = false
        onRawQuaternion = null
        sensorManager?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!active) return
        val qArr = FloatArray(4)
        SensorManager.getQuaternionFromVector(qArr, event.values)
        // Android returns [w, x, y, z] in ENU (Z-up) space — matches Second Life's Z-up world frame.
        val raw = Quat(qArr[1], qArr[2], qArr[3], qArr[0]).normalized()
        onRawQuaternion?.invoke(raw)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

/**
 * Probes installed Android OpenXR runtimes (`org.khronos.openxr.OpenXRRuntimeService`, Android XR,
 * Meta Horizon OS, Pico XR, Steam Link XR) and binds Android's hardware rotation-vector sensor
 * (`TYPE_GAME_ROTATION_VECTOR` / `TYPE_ROTATION_VECTOR`) via [RotationVectorSensorStream] to supply
 * smooth low-latency head pose rotations into [app.linkpoint.core.scene.CameraRig.stereo].
 */
class OpenXrSessionManager constructor(
    initialStatus: XrRuntimeStatus,
    private val hasRotationSensor: Boolean,
    private val displayRotationProvider: () -> Int = { Surface.ROTATION_0 },
    private val onStartSensor: (((Quat) -> Unit) -> Boolean)? = null,
    private val onStopSensor: (() -> Unit)? = null,
) {
    constructor(
        context: Context,
        sensorStream: RotationVectorSensorStream = RotationVectorSensorStream(context),
        displayRotationProvider: () -> Int = { resolveActiveDisplayRotation(context) },
    ) : this(
        initialStatus = probeRuntime(context, sensorStream.hasRotationSensor),
        hasRotationSensor = sensorStream.hasRotationSensor,
        displayRotationProvider = displayRotationProvider,
        onStartSensor = { cb -> sensorStream.start(SensorManager.SENSOR_DELAY_GAME, cb) },
        onStopSensor = { sensorStream.stop() },
    )

    private val _status = MutableStateFlow(initialStatus)
    val status: StateFlow<XrRuntimeStatus> = _status

    @Volatile private var baseOrientationInv: Quat? = null

    @Volatile private var lastRawQuat: Quat = Quat.IDENTITY

    @Volatile private var currentDeltaQuat: Quat = Quat.IDENTITY

    @Volatile private var active = false

    @Volatile var onHeadPose: ((Quat) -> Unit)? = null

    fun startTracking() {
        if (active) return
        if (!hasRotationSensor) return
        baseOrientationInv = null
        currentDeltaQuat = Quat.IDENTITY
        active = onStartSensor?.invoke(::handleRawQuaternion) ?: true
        _status.value = _status.value.copy(trackingActive = active)
    }

    fun stopTracking() {
        if (!active) return
        active = false
        onStopSensor?.invoke()
        currentDeltaQuat = Quat.IDENTITY
        onHeadPose?.invoke(Quat.IDENTITY)
        _status.value = _status.value.copy(trackingActive = false, headYawDeg = 0f, headPitchDeg = 0f)
    }

    /** Zero the current head pose so the user's current direction becomes forward. */
    fun recenter() {
        baseOrientationInv = lastRawQuat.inverse()
        currentDeltaQuat = Quat.IDENTITY
        onHeadPose?.invoke(Quat.IDENTITY)
        _status.value = _status.value.copy(headYawDeg = 0f, headPitchDeg = 0f)
    }

    fun handleRawQuaternion(raw: Quat) {
        if (!active) return
        val normalizedRaw = raw.normalized()
        lastRawQuat = normalizedRaw
        val invBase = baseOrientationInv ?: normalizedRaw.inverse().also { baseOrientationInv = it }
        val deviceDelta = (invBase * normalizedRaw).normalized()
        val displayDelta = HandheldGyroViewfinderController.remapDeltaToDisplayFrame(
            deviceLocalDelta = deviceDelta,
            surfaceRotation = displayRotationProvider(),
        )
        val cameraLocalDelta = displayDeltaToCameraLocal(displayDelta)
        currentDeltaQuat = cameraLocalDelta
        onHeadPose?.invoke(cameraLocalDelta)

        val (yawDeg, pitchDeg) = extractHeadYawPitchDeg(cameraLocalDelta)
        _status.value = _status.value.copy(
            trackingActive = true,
            headYawDeg = yawDeg,
            headPitchDeg = pitchDeg,
        )
    }

    companion object {
        val KNOWN_XR_PACKAGES = listOf(
            "com.google.android.xr.runtime",
            "com.oculus.vrruntimeservice",
            "com.meta.xr.runtime",
            "com.pvr.openxr",
            "org.freedesktop.monado.openxr_runtime",
        )

        /**
         * Convert a display-frame delta quaternion (`+X` right, `+Y` up, `+Z` out of screen)
         * into the standardized camera-local head rotation frame (`+X` forward, `+Y` left, `+Z` up)
         * consumed by [app.linkpoint.core.scene.CameraRig.resolveStereoEyes].
         */
        fun displayDeltaToCameraLocal(displayDelta: Quat): Quat {
            val q = displayDelta.normalized()
            return Quat(-q.z, -q.x, q.y, q.w)
        }

        /**
         * Extract HUD `(headYawDeg, headPitchDeg)` from a standardized camera-local head rotation
         * quaternion (`+X` forward, `+Y` left, `+Z` up).
         */
        fun extractHeadYawPitchDeg(cameraLocalDelta: Quat): Pair<Float, Float> {
            val fwd = cameraLocalDelta.normalized().rotate(Vec3(1f, 0f, 0f))
            val yawRad = atan2(fwd.y, fwd.x)
            val pitchRad = asin(fwd.z.coerceIn(-1f, 1f))
            return Math.toDegrees(yawRad.toDouble()).toFloat() to
                Math.toDegrees(pitchRad.toDouble()).toFloat()
        }

        private fun probeRuntime(context: Context, hasRotationSensor: Boolean): XrRuntimeStatus {
            val pm = context.packageManager
            val openXrIntent = Intent("org.khronos.openxr.OpenXRRuntimeService")
            val services = runCatching {
                pm.queryIntentServicesCompat(openXrIntent, PackageManager.MATCH_ALL)
            }.getOrDefault(emptyList())
            val detectedPkg = services.firstOrNull()?.serviceInfo?.packageName
                ?: KNOWN_XR_PACKAGES.firstOrNull { pkg ->
                    runCatching {
                        val info = pm.getPackageInfoCompat(pkg, 0)
                        info != null
                    }.getOrDefault(false)
                }
            val kind = when {
                detectedPkg == null -> if (hasRotationSensor) {
                    XrRuntimeKind.STEREO_HARDWARE_IMU
                } else {
                    XrRuntimeKind.STEREO_SIDE_BY_SIDE
                }

                detectedPkg.contains("oculus", true) || detectedPkg.contains("meta", true) -> XrRuntimeKind.META

                detectedPkg.contains("google", true) || detectedPkg.contains("android.xr", true) -> XrRuntimeKind.ANDROID_XR

                detectedPkg.contains("pico", true) -> XrRuntimeKind.PICO

                detectedPkg.contains("monado", true) -> XrRuntimeKind.MONADO

                else -> XrRuntimeKind.OPENXR_PACKAGE
            }
            return XrRuntimeStatus(
                openXrDetected = detectedPkg != null,
                runtimeName = if (kind == XrRuntimeKind.OPENXR_PACKAGE) {
                    "OpenXR ($detectedPkg)"
                } else {
                    kind.englishName
                },
                runtimeKind = kind,
                runtimePackage = detectedPkg,
                hasRotationSensor = hasRotationSensor,
                trackingActive = false,
            )
        }
    }
}
