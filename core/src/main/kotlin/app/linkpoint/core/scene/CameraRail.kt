package app.linkpoint.core.scene

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID
import kotlin.math.PI

/** Easing curve applied to normalized [CameraRail] playback progress `t in [0, 1]`. */
enum class CameraRailEasing(val label: String) {
    LINEAR("Linear"),
    EASE_IN_OUT("Ease In/Out"),
    EASE_IN("Ease In"),
    EASE_OUT("Ease Out"),
    ;

    fun apply(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return when (this) {
            LINEAR -> c
            EASE_IN_OUT -> c * c * (3f - 2f * c)
            EASE_IN -> c * c
            EASE_OUT -> 1f - (1f - c) * (1f - c)
        }
    }
}

/** Playback direction for procedural [CameraRailPreset] sweeps. */
enum class CameraRailDirection(
    val label: String,
    val shortKey: String,
    val sign: Float,
) {
    CLOCKWISE("CW", "cw", -1f),
    COUNTER_CLOCKWISE("CCW", "ccw", 1f),
}

/**
 * Immutable snapshot of a [CameraRig] pose used to anchor procedural [CameraRailPreset] builds
 * across Preview, Record, and Save actions and to restore pre-preview poses.
 */
data class CameraRailAnchorPose(
    val mode: CameraMode,
    val yaw: Float,
    val pitch: Float,
    val distance: Float,
    val fovDegrees: Float,
    val rollDegrees: Float,
    val focusTarget: Vec3? = null,
    val freeOffset: Vec3 = Vec3.ZERO,
    val maxDistance: Float = CameraRig.MAX_DISTANCE,
)

/**
 * One-tap procedural camera motion presets that generate 5 to 8 [CameraBookmark] keyframes
 * relative to the active avatar or focus target for execution through [CameraRailPlayer].
 */
enum class CameraRailPreset(
    val label: String,
    val keyframeCount: Int,
) {
    ORBIT_360("360° Orbit", keyframeCount = 8),
    ARC_180("180° Arc", keyframeCount = 6),
    PEDESTAL_RISE("Pedestal Rise", keyframeCount = 5),
    DOLLY_PUSH_IN("Dolly Push-In", keyframeCount = 5),
    ;

    fun defaultRailName(
        durationSeconds: Float,
        direction: CameraRailDirection = CameraRailDirection.CLOCKWISE,
    ): String {
        val roundedSec = durationSeconds
            .takeIf { it.isFinite() }
            ?.coerceIn(CameraRail.MIN_DURATION_SECONDS, CameraRail.MAX_DURATION_SECONDS)
            ?.toInt()
            ?: CameraRail.DEFAULT_DURATION_SECONDS.toInt()
        return "$label ${direction.label} (${roundedSec}s)"
    }

    /**
     * Build a [CameraRail] anchored on an immutable [CameraRailAnchorPose] snapshot so repeated
     * Preview, Record, and Save actions produce identical trajectories even if the live camera
     * moves during playback.
     */
    fun buildRailFromAnchor(
        anchor: CameraRailAnchorPose,
        direction: CameraRailDirection = CameraRailDirection.CLOCKWISE,
        durationSeconds: Float = CameraRail.DEFAULT_DURATION_SECONDS,
        easing: CameraRailEasing = CameraRailEasing.EASE_IN_OUT,
        recordOnPlay: Boolean = false,
        id: String = UUID.randomUUID().toString(),
        name: String = defaultRailName(durationSeconds, direction),
    ): CameraRail = buildRail(
        startYaw = anchor.yaw,
        basePitch = anchor.pitch,
        baseDistance = anchor.distance,
        fovDegrees = anchor.fovDegrees,
        rollDegrees = anchor.rollDegrees,
        focusTarget = anchor.focusTarget,
        maxDistance = anchor.maxDistance,
        direction = direction,
        durationSeconds = durationSeconds,
        easing = easing,
        recordOnPlay = recordOnPlay,
        id = id,
        name = name,
    )

    /**
     * Build a [CameraRail] with [keyframeCount] (5..8) keyframes anchored on the provided camera
     * pose. When [focusTarget] is non-null, keyframes orbit/track that world point; otherwise
     * they orbit the active avatar in [CameraMode.FOCUS] (which [CameraRig.applyRailPose]
     * automatically clamps to [CameraMode.ORBIT] if RLVa `@camunlock=n` is active).
     */
    fun buildRail(
        startYaw: Float = 0f,
        basePitch: Float = CameraRig.DEFAULT_PITCH,
        baseDistance: Float = CameraRig.DEFAULT_DISTANCE,
        fovDegrees: Float = 60f,
        rollDegrees: Float = 0f,
        focusTarget: Vec3? = null,
        maxDistance: Float = CameraRig.MAX_DISTANCE,
        direction: CameraRailDirection = CameraRailDirection.CLOCKWISE,
        durationSeconds: Float = CameraRail.DEFAULT_DURATION_SECONDS,
        easing: CameraRailEasing = CameraRailEasing.EASE_IN_OUT,
        recordOnPlay: Boolean = false,
        id: String = UUID.randomUUID().toString(),
        name: String = defaultRailName(durationSeconds, direction),
    ): CameraRail {
        val safeStartYaw = if (startYaw.isFinite()) CameraRig.wrapAngle(startYaw) else 0f
        val safePitch = if (basePitch.isFinite()) basePitch.coerceIn(-0.45f, 1.42f) else CameraRig.DEFAULT_PITCH
        val safeMaxDist = if (maxDistance.isFinite()) {
            maxDistance.coerceAtLeast(CameraRig.MIN_DISTANCE)
        } else {
            CameraRig.MAX_DISTANCE
        }
        val safeDistance = if (baseDistance.isFinite()) {
            baseDistance.coerceIn(CameraRig.MIN_DISTANCE, safeMaxDist)
        } else {
            CameraRig.DEFAULT_DISTANCE.coerceIn(CameraRig.MIN_DISTANCE, safeMaxDist)
        }
        val safeFov = if (fovDegrees.isFinite()) {
            fovDegrees.coerceIn(CameraRig.MIN_FOV_DEGREES, CameraRig.MAX_FOV_DEGREES)
        } else {
            60f
        }
        val safeRoll = if (rollDegrees.isFinite()) {
            rollDegrees.coerceIn(CameraRig.MIN_ROLL_DEGREES, CameraRig.MAX_ROLL_DEGREES)
        } else {
            0f
        }
        val safeDuration = if (durationSeconds.isFinite()) {
            durationSeconds.coerceIn(CameraRail.MIN_DURATION_SECONDS, CameraRail.MAX_DURATION_SECONDS)
        } else {
            CameraRail.DEFAULT_DURATION_SECONDS
        }
        val count = keyframeCount.coerceIn(5, CameraRail.MAX_KEYFRAMES)
        val segments = (count - 1).toFloat()
        val keyframes = List(count) { index ->
            val t = index.toFloat() / segments
            val (kfYaw, kfPitch, kfDist) = when (this) {
                ORBIT_360 -> {
                    val yaw = CameraRig.wrapAngle(safeStartYaw + direction.sign * (2.0 * PI).toFloat() * t)
                    Triple(yaw, safePitch, safeDistance)
                }

                ARC_180 -> {
                    val yaw = CameraRig.wrapAngle(safeStartYaw + direction.sign * PI.toFloat() * t)
                    Triple(yaw, safePitch, safeDistance)
                }

                PEDESTAL_RISE -> {
                    val lowPitch = (safePitch - 0.35f).coerceIn(-0.40f, 1.35f)
                    val highPitch = (lowPitch + 0.85f).coerceIn(lowPitch + 0.15f, 1.38f)
                    val pitch = lowPitch + (highPitch - lowPitch) * t
                    val yaw = CameraRig.wrapAngle(safeStartYaw + direction.sign * 0.18f * t)
                    Triple(yaw, pitch, safeDistance)
                }

                DOLLY_PUSH_IN -> {
                    val startDist = (safeDistance * 1.45f).coerceIn(CameraRig.MIN_DISTANCE + 0.4f, safeMaxDist)
                    val endDist = (safeDistance * 0.55f).coerceIn(CameraRig.MIN_DISTANCE, (startDist - 0.25f).coerceAtLeast(CameraRig.MIN_DISTANCE))
                    val dist = startDist + (endDist - startDist) * t
                    val pitch = (safePitch + 0.08f * (1f - t)).coerceIn(-0.45f, 1.42f)
                    val yaw = CameraRig.wrapAngle(safeStartYaw + direction.sign * 0.12f * t)
                    Triple(yaw, pitch, dist)
                }
            }
            CameraBookmark(
                id = "${this.name.lowercase()}_kf_${index + 1}",
                name = "$label #${index + 1}",
                yaw = kfYaw,
                pitch = kfPitch,
                distance = kfDist,
                fovDegrees = safeFov,
                mode = CameraMode.FOCUS,
                focusTarget = focusTarget,
                freeOffset = Vec3.ZERO,
                rollDegrees = safeRoll,
            )
        }
        return CameraRail(
            id = id,
            name = name,
            keyframes = keyframes,
            durationSeconds = safeDuration,
            easing = easing,
            recordOnPlay = recordOnPlay,
        )
    }
}

/**
 * Multi-keyframe cinematic camera rail chaining 2 to 8 [CameraBookmark] poses with configurable
 * duration, easing curve, and optional record-on-play flag.
 */
data class CameraRail(
    val id: String,
    val name: String,
    val keyframes: List<CameraBookmark>,
    val durationSeconds: Float = DEFAULT_DURATION_SECONDS,
    val easing: CameraRailEasing = CameraRailEasing.EASE_IN_OUT,
    val recordOnPlay: Boolean = false,
) {
    val isValid: Boolean
        get() = name.isNotBlank() &&
            keyframes.size in MIN_KEYFRAMES..MAX_KEYFRAMES &&
            durationSeconds.isFinite() &&
            durationSeconds >= MIN_DURATION_SECONDS

    companion object {
        const val MIN_KEYFRAMES = 2
        const val MAX_KEYFRAMES = 8
        const val MIN_DURATION_SECONDS = 1f
        const val MAX_DURATION_SECONDS = 120f
        const val DEFAULT_DURATION_SECONDS = 8f
        const val MAX_SAVED_RAILS = 20
        const val MAX_NAME_LENGTH = 64
    }
}

/**
 * JSON persistence codec for [CameraRail] lists. Malformed payloads decode to an empty list,
 * rails with fewer than 2 keyframes or blank names are dropped, keyframe lists are capped to
 * [CameraRail.MAX_KEYFRAMES], and numeric fields are clamped to safe rig limits.
 */
object CameraRailCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun encode(rails: List<CameraRail>): String {
        val arr = buildJsonArray {
            for (rail in rails.take(CameraRail.MAX_SAVED_RAILS)) {
                val name = rail.name.trim().take(CameraRail.MAX_NAME_LENGTH)
                val kfs = rail.keyframes.take(CameraRail.MAX_KEYFRAMES)
                if (name.isEmpty() || kfs.size < CameraRail.MIN_KEYFRAMES) continue
                val duration = if (rail.durationSeconds.isFinite()) {
                    rail.durationSeconds.coerceIn(CameraRail.MIN_DURATION_SECONDS, CameraRail.MAX_DURATION_SECONDS)
                } else {
                    CameraRail.DEFAULT_DURATION_SECONDS
                }
                add(
                    buildJsonObject {
                        put("id", rail.id.trim().take(64).ifEmpty { name })
                        put("name", name)
                        put("durationSeconds", duration.toDouble())
                        put("easing", rail.easing.name)
                        put("recordOnPlay", rail.recordOnPlay)
                        put("keyframes", json.parseToJsonElement(CameraBookmarkCodec.encode(kfs)))
                    },
                )
            }
        }
        return arr.toString()
    }

    fun decode(raw: String?): List<CameraRail> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(raw.trim()) }.getOrNull() ?: return emptyList()
        val arr = when (root) {
            is JsonArray -> root
            is JsonObject -> root["items"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        val out = ArrayList<CameraRail>(minOf(arr.size, CameraRail.MAX_SAVED_RAILS))
        for (elem in arr) {
            if (out.size >= CameraRail.MAX_SAVED_RAILS) break
            val obj = elem as? JsonObject ?: continue
            val name = runCatching { obj["name"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                ?.trim()
                ?.take(CameraRail.MAX_NAME_LENGTH)
            if (name.isNullOrEmpty()) continue
            val kfArray = obj["keyframes"] as? JsonArray ?: continue
            val keyframes = CameraBookmarkCodec.decode(kfArray.toString()).take(CameraRail.MAX_KEYFRAMES)
            if (keyframes.size < CameraRail.MIN_KEYFRAMES) continue
            val id = runCatching { obj["id"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                ?.trim()
                ?.take(64)
                .orEmpty()
                .ifEmpty { name }
            val duration = runCatching { obj["durationSeconds"]?.jsonPrimitive?.doubleOrNull?.toFloat() }.getOrNull()
                ?.takeIf { it.isFinite() }
                ?.coerceIn(CameraRail.MIN_DURATION_SECONDS, CameraRail.MAX_DURATION_SECONDS)
                ?: CameraRail.DEFAULT_DURATION_SECONDS
            val easingName = runCatching { obj["easing"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            val easing = CameraRailEasing.entries.firstOrNull { it.name == easingName }
                ?: CameraRailEasing.EASE_IN_OUT
            val recordOnPlay = runCatching { obj["recordOnPlay"]?.jsonPrimitive?.booleanOrNull }.getOrNull() ?: false
            out += CameraRail(
                id = id,
                name = name,
                keyframes = keyframes,
                durationSeconds = duration,
                easing = easing,
                recordOnPlay = recordOnPlay,
            )
        }
        return out
    }
}

/** Immutable UI-observable playback state of [CameraRailPlayer]. */
data class CameraRailPlaybackState(
    val isPlaying: Boolean = false,
    val railId: String? = null,
    val railName: String? = null,
    val progress: Float = 0f,
    val elapsedSeconds: Float = 0f,
    val durationSeconds: Float = 0f,
    val recordingActive: Boolean = false,
    val activeDofFocusDistanceMeters: Float? = null,
)

/**
 * Pure-JVM Catmull-Rom multi-keyframe camera rail player.
 *
 * Stepped per frame alongside [CameraRig.stepFollowCam] before [CameraRig.resolveMono].
 * Interpolates position (`focusTarget` / `freeOffset`), `pitch`, `distance`, `fovDegrees`,
 * `rollDegrees`, and shortest-arc unwrapped `yaw` smoothly through 2 to 8 keyframes while
 * enforcing active RLVa distance, unlock, and mouselook limits on every frame.
 */
class CameraRailPlayer {
    private val _stateFlow = MutableStateFlow(CameraRailPlaybackState())
    val stateFlow: StateFlow<CameraRailPlaybackState> = _stateFlow.asStateFlow()

    @Volatile
    private var activeRail: CameraRail? = null

    @Volatile
    var currentDofFocusDistanceMeters: Float? = null
        private set

    private var unwrappedYaws: FloatArray = FloatArray(0)
    private var elapsedSeconds: Float = 0f
    private var recordingActive: Boolean = false
    private var onCompletedCallback: ((Boolean) -> Unit)? = null
    private var prePlaybackPose: CameraRailAnchorPose? = null
    private var restoreTargetRig: CameraRig? = null

    val isPlaying: Boolean
        get() = activeRail != null

    /**
     * Begin playing [rail]. Returns `false` if the rail has fewer than 2 keyframes or an
     * invalid duration. Optional [onCompleted] receives `true` when the rail finishes naturally
     * and `false` when cancelled early. When [restorePoseOnEnd] is `true`, [recordingActive] is
     * `false`, and [rig] is supplied, the rig's pre-preview pose is captured and restored when
     * playback completes or cancels (unless RLVa mouselook lock is active).
     */
    fun start(
        rail: CameraRail,
        recordingActive: Boolean = rail.recordOnPlay,
        restorePoseOnEnd: Boolean = false,
        rig: CameraRig? = null,
        onCompleted: ((completedNaturally: Boolean) -> Unit)? = null,
    ): Boolean {
        val kfs = rail.keyframes.take(CameraRail.MAX_KEYFRAMES)
        if (kfs.size < CameraRail.MIN_KEYFRAMES) return false
        val safeDuration = if (rail.durationSeconds.isFinite()) {
            rail.durationSeconds.coerceIn(CameraRail.MIN_DURATION_SECONDS, CameraRail.MAX_DURATION_SECONDS)
        } else {
            return false
        }
        val normalizedRail = rail.copy(keyframes = kfs, durationSeconds = safeDuration)
        // Pre-unwrap yaw angles using shortest-arc deltas so Catmull-Rom never spins across ±PI.
        val yaws = FloatArray(kfs.size)
        yaws[0] = CameraRig.wrapAngle(kfs[0].yaw)
        for (i in 1 until kfs.size) {
            val prevWrapped = CameraRig.wrapAngle(yaws[i - 1])
            val delta = CameraRig.wrapAngle(kfs[i].yaw - prevWrapped)
            yaws[i] = yaws[i - 1] + delta
        }
        // Cancel any previously running rail (restoring its pre-preview pose if active) before capturing the new start pose.
        cancel()
        val capturedPose = if (restorePoseOnEnd && !recordingActive && rig != null) {
            rig.captureRailAnchorPose()
        } else {
            null
        }
        activeRail = normalizedRail
        currentDofFocusDistanceMeters = kfs.firstOrNull()?.dofFocusDistanceMeters
            ?.takeIf { it.isFinite() }
            ?.coerceIn(CinematicLook.MIN_DOF_FOCUS_DISTANCE_METERS, CinematicLook.MAX_DOF_FOCUS_DISTANCE_METERS)
        unwrappedYaws = yaws
        elapsedSeconds = 0f
        this.recordingActive = recordingActive
        onCompletedCallback = onCompleted
        prePlaybackPose = capturedPose
        restoreTargetRig = if (capturedPose != null) rig else null
        _stateFlow.value = CameraRailPlaybackState(
            isPlaying = true,
            railId = normalizedRail.id,
            railName = normalizedRail.name,
            progress = 0f,
            elapsedSeconds = 0f,
            durationSeconds = safeDuration,
            recordingActive = recordingActive,
            activeDofFocusDistanceMeters = currentDofFocusDistanceMeters,
        )
        return true
    }

    /** Immediately cancel active rail playback without trapping the camera. */
    fun cancel() {
        val hadActive = activeRail != null
        val cb = onCompletedCallback
        val savedPose = prePlaybackPose
        val targetRig = restoreTargetRig
        activeRail = null
        currentDofFocusDistanceMeters = null
        unwrappedYaws = FloatArray(0)
        elapsedSeconds = 0f
        recordingActive = false
        onCompletedCallback = null
        prePlaybackPose = null
        restoreTargetRig = null
        if (hadActive || _stateFlow.value.isPlaying) {
            _stateFlow.value = CameraRailPlaybackState()
        }
        if (hadActive && savedPose != null && targetRig != null && !targetRig.isMouselookForced()) {
            targetRig.restoreRailAnchorPose(savedPose)
        }
        if (hadActive) {
            cb?.invoke(false)
        }
    }

    /**
     * Advance rail playback by [dtSeconds] and apply the interpolated pose to [rig].
     * Returns `true` if a rail frame was applied, `false` if idle or cancelled due to RLVa lock.
     */
    fun step(
        dtSeconds: Float,
        rig: CameraRig,
    ): Boolean {
        val rail = activeRail ?: return false
        if (rig.isMouselookForced()) {
            cancel()
            return false
        }
        val safeDt = if (dtSeconds.isFinite() && dtSeconds > 0f) dtSeconds else 0f
        elapsedSeconds += safeDt
        val rawT = (elapsedSeconds / rail.durationSeconds).coerceIn(0f, 1f)
        val easedT = rail.easing.apply(rawT)
        applyInterpolatedPose(rail, easedT, rig)

        if (rawT >= 1f) {
            val cb = onCompletedCallback
            val savedPose = prePlaybackPose
            activeRail = null
            currentDofFocusDistanceMeters = null
            unwrappedYaws = FloatArray(0)
            elapsedSeconds = 0f
            recordingActive = false
            onCompletedCallback = null
            prePlaybackPose = null
            restoreTargetRig = null
            _stateFlow.value = CameraRailPlaybackState()
            if (savedPose != null && !rig.isMouselookForced()) {
                rig.restoreRailAnchorPose(savedPose)
            }
            cb?.invoke(true)
        } else {
            _stateFlow.value = CameraRailPlaybackState(
                isPlaying = true,
                railId = rail.id,
                railName = rail.name,
                progress = rawT,
                elapsedSeconds = elapsedSeconds,
                durationSeconds = rail.durationSeconds,
                recordingActive = recordingActive,
                activeDofFocusDistanceMeters = currentDofFocusDistanceMeters,
            )
        }
        return true
    }

    private fun applyInterpolatedPose(
        rail: CameraRail,
        easedT: Float,
        rig: CameraRig,
    ) {
        val kfs = rail.keyframes
        val segCount = kfs.size - 1
        val scaled = easedT.coerceIn(0f, 1f) * segCount.toFloat()
        val seg = scaled.toInt().coerceIn(0, segCount - 1)
        val u = (scaled - seg.toFloat()).coerceIn(0f, 1f)

        val i0 = (seg - 1).coerceAtLeast(0)
        val i1 = seg
        val i2 = (seg + 1).coerceAtMost(kfs.lastIndex)
        val i3 = (seg + 2).coerceAtMost(kfs.lastIndex)

        val k0 = kfs[i0]
        val k1 = kfs[i1]
        val k2 = kfs[i2]
        val k3 = kfs[i3]

        val interpYaw = CameraRig.wrapAngle(
            catmullRom(unwrappedYaws[i0], unwrappedYaws[i1], unwrappedYaws[i2], unwrappedYaws[i3], u),
        )
        val interpPitch = catmullRom(k0.pitch, k1.pitch, k2.pitch, k3.pitch, u)
        val interpDistance = catmullRom(k0.distance, k1.distance, k2.distance, k3.distance, u)
        val interpFov = catmullRom(k0.fovDegrees, k1.fovDegrees, k2.fovDegrees, k3.fovDegrees, u)
        val interpRoll = catmullRom(k0.rollDegrees, k1.rollDegrees, k2.rollDegrees, k3.rollDegrees, u)

        val targetMode = if (u < 0.5f) k1.mode else k2.mode
        val interpFreeOffset = catmullRomVec3(k0.freeOffset, k1.freeOffset, k2.freeOffset, k3.freeOffset, u)
        val interpFocusTarget = if (k1.focusTarget != null || k2.focusTarget != null) {
            val f1 = k1.focusTarget ?: k2.focusTarget ?: Vec3.ZERO
            val f2 = k2.focusTarget ?: k1.focusTarget ?: Vec3.ZERO
            val f0 = k0.focusTarget ?: f1
            val f3 = k3.focusTarget ?: f2
            catmullRomVec3(f0, f1, f2, f3, u)
        } else {
            null
        }

        val interpDofFocusDistance = if (k1.dofFocusDistanceMeters != null || k2.dofFocusDistanceMeters != null) {
            val d1 = (k1.dofFocusDistanceMeters ?: k2.dofFocusDistanceMeters ?: CinematicLook.DEFAULT_DOF_FOCUS_DISTANCE_METERS)
            val d2 = (k2.dofFocusDistanceMeters ?: k1.dofFocusDistanceMeters ?: CinematicLook.DEFAULT_DOF_FOCUS_DISTANCE_METERS)
            val d0 = k0.dofFocusDistanceMeters ?: d1
            val d3 = k3.dofFocusDistanceMeters ?: d2
            val sampled = catmullRom(d0, d1, d2, d3, u)
            if (sampled.isFinite()) {
                sampled.coerceIn(
                    CinematicLook.MIN_DOF_FOCUS_DISTANCE_METERS,
                    CinematicLook.MAX_DOF_FOCUS_DISTANCE_METERS,
                )
            } else {
                null
            }
        } else {
            null
        }
        currentDofFocusDistanceMeters = interpDofFocusDistance

        rig.applyRailPose(
            mode = targetMode,
            yaw = interpYaw,
            pitch = interpPitch,
            distance = interpDistance,
            fovDegrees = interpFov,
            rollDegrees = interpRoll,
            focusTarget = interpFocusTarget,
            freeOffset = interpFreeOffset,
        )
    }

    companion object {
        /** Uniform Catmull-Rom spline interpolation between [p1] (`u = 0`) and [p2] (`u = 1`). */
        fun catmullRom(
            p0: Float,
            p1: Float,
            p2: Float,
            p3: Float,
            u: Float,
        ): Float {
            val t = u.coerceIn(0f, 1f)
            val t2 = t * t
            val t3 = t2 * t
            return 0.5f * (
                (2f * p1) +
                    (-p0 + p2) * t +
                    (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                    (-p0 + 3f * p1 - 3f * p2 + p3) * t3
                )
        }

        fun catmullRomVec3(
            p0: Vec3,
            p1: Vec3,
            p2: Vec3,
            p3: Vec3,
            u: Float,
        ): Vec3 = Vec3(
            x = catmullRom(p0.x, p1.x, p2.x, p3.x, u),
            y = catmullRom(p0.y, p1.y, p2.y, p3.y, u),
            z = catmullRom(p0.z, p1.z, p2.z, p3.z, u),
        )
    }
}
