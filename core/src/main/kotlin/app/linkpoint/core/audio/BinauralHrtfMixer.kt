package app.linkpoint.core.audio

import app.linkpoint.core.scene.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Software binaural HRTF audio mixer rendering up to [MAX_SOURCES] simultaneous 3D mono PCM sources
 * into interleaved 16-bit stereo PCM at [SAMPLE_RATE_HZ] (44.1 kHz) in [BLOCK_FRAMES]-frame (5.8 ms)
 * blocks. Works on any headphones regardless of Android Spatializer support.
 *
 * Acoustic model per active source:
 * 1. **3D ear-space projection + optional head-tracking delta**: Transforms world source offset into
 *    listener `(right, forward, up)` coordinates and applies the inverse head-tracking quaternion so
 *    head rotations naturally rotate the soundfield.
 * 2. **Woodworth-Schlosberg ITD**: Spherical-head interaural time difference (radius 8.75 cm, c = 343 m/s,
 *    up to ~0.66 ms / ~29 samples) implemented via a 64-sample fractional linear-interpolated ring buffer.
 * 3. **Brown-Duda KEMAR head-shadow filter**: 1st-order IIR shelf per ear with exact unity DC gain and
 *    angle-dependent high-frequency head shadow (ipsilateral presence / contralateral attenuation) plus
 *    broadband ILD weighting.
 * 4. **Pinna elevation notch & front-back spectral cue**: Lightweight per-ear biquad filter shifting a
 *    pinna notch across elevation and subtly softening rear sources to resolve front/back confusion.
 * 5. **Environmental acoustics (post-mix, spatial sources only)**: Zero-allocation smoothed 2nd-order
 *    low-pass biquad for underwater submersion and outdoor storm air absorption, plus a lightweight
 *    stereo Schroeder/Freeverb tail for indoor enclosure. Bypasses to bit-identical dry output when
 *    disabled via [setEnvironmentAcousticsEnabled].
 * 6. **Click-free gain ramping & soft limiter**: Smooth per-block gain interpolation and a soft-clipping
 *    output limiter so 16 loud simultaneous sources never harsh-clip.
 *
 * Threading:
 * - Control methods ([setListenerPose], [setHeadTrackingRotation], [setAcousticEnvironment],
 *   [setEnvironmentAcousticsEnabled], [startSource], [updateSourcePose], [updateStereoFallback],
 *   [stopSource], [stopAll]) acquire [lock] briefly with zero large allocations.
 * - [renderBlock] snapshots control state under [lock] with zero per-block heap allocations,
 *   executes all per-source HRTF and post-mix environmental DSP strictly outside [lock], briefly
 *   re-acquires [lock] only to commit finished one-shot sources, and invokes [onChannelFinished]
 *   strictly outside [lock].
 */
class BinauralHrtfMixer(
    val sampleRateHz: Int = SAMPLE_RATE_HZ,
    val maxSources: Int = MAX_SOURCES,
    @Volatile var onChannelFinished: (Int) -> Unit = {},
    @Volatile var onChannelLoopWrapped: (Int) -> Unit = {},
) {
    private val lock = Any()

    // Current listener pose in Second Life Z-up coordinates.
    private var listenerPos = Vec3.ZERO
    private var listenerFwd = Vec3(1f, 0f, 0f)
    private var listenerRight = Vec3(0f, -1f, 0f)
    private var listenerUp = Vec3(0f, 0f, 1f)

    // Head-tracking delta quaternion (unit quaternion representing head rotation from neutral).
    private var headQx = 0f
    private var headQy = 0f
    private var headQz = 0f
    private var headQw = 1f
    private var hasHeadRotation = false

    private val slots = Array(maxSources.coerceAtLeast(1)) { ControlSlot() }
    private val blockSnapshots = Array(slots.size) { BlockSlotSnapshot() }
    private val renderSlots = Array(slots.size) { RenderSlot() }
    private var nextGeneration = 1L
    private var activeSourceLimit: Int = slots.size
    private val mixFloatScratch = FloatArray(BLOCK_FRAMES * 2)
    private val nonSpatialFloatScratch = FloatArray(BLOCK_FRAMES * 2)
    private val finishedScratch = IntArray(slots.size)
    private val finishedGenerationsScratch = LongArray(slots.size)
    private val wrappedScratch = IntArray(slots.size)
    private val wrappedGenerationsScratch = LongArray(slots.size)

    // Environmental acoustics control state (guarded by lock).
    private var environmentAcousticsEnabled = true
    private var targetUnderwater = 0f
    private var targetIndoor = 0f
    private var targetRoomSize = AcousticEnvironmentState.DEFAULT_ROOM_SIZE_METERS
    private var targetWeather = 0f
    private var resetEnvStatePending = false

    // Audio-thread-only smoothed environmental DSP state (zero per-block allocations).
    private var smoothUnderwater = 0f
    private var smoothIndoor = 0f
    private var smoothRoomSize = AcousticEnvironmentState.DEFAULT_ROOM_SIZE_METERS
    private var smoothWeather = 0f
    private var envReverbTailActive = false

    // Direct Form II Transposed stereo low-pass biquad state.
    private var lpfZ1L = 0f
    private var lpfZ2L = 0f
    private var lpfZ1R = 0f
    private var lpfZ2R = 0f

    // Lazily allocated lightweight stereo Schroeder/Freeverb reverb tail (allocated only when indoor reverb activates).
    @Volatile
    private var reverb: StereoSchroederReverb? = null

    /** Exposed internally for unit tests verifying lazy reverb allocation and teardown. */
    internal val isReverbAllocated: Boolean
        get() = reverb != null

    /** Current active source slot cap (in `1..slots.size`). */
    val currentActiveSourceLimit: Int
        get() = synchronized(lock) { activeSourceLimit }

    /**
     * Dynamically caps active binaural source slots without recreating the mixer or audio render
     * thread. Any active slots above [limit] are relocated into free slots below [limit] or cleared.
     */
    fun setActiveSourceLimit(limit: Int) {
        var evictedIds: IntArray? = null
        var evictedCount = 0
        synchronized(lock) {
            val clamped = limit.coerceIn(1, slots.size)
            activeSourceLimit = clamped
            for (i in clamped until slots.size) {
                val slot = slots[i]
                if (!slot.active) continue
                var freeIdx = -1
                for (j in 0 until clamped) {
                    if (!slots[j].active) {
                        freeIdx = j
                        break
                    }
                }
                if (freeIdx >= 0) {
                    val tmp = slots[freeIdx]
                    slots[freeIdx] = slot
                    slots[i] = tmp
                } else {
                    val ids = evictedIds ?: IntArray(slots.size - clamped).also { evictedIds = it }
                    ids[evictedCount++] = slot.channel
                    slot.clear()
                }
            }
        }
        if (evictedCount > 0) {
            val ids = evictedIds ?: return
            val callback = onChannelFinished
            for (i in 0 until evictedCount) {
                callback(ids[i])
            }
        }
    }

    val activeSourceCount: Int
        get() = synchronized(lock) {
            var count = 0
            for (i in 0 until activeSourceLimit) {
                if (slots[i].active) count++
            }
            count
        }

    fun setListenerPose(listener: Listener) {
        val fwd = normalizeOrDefault(listener.forward, Vec3(1f, 0f, 0f))
        val rawRight = fwd.cross(listener.up)
        val right = normalizeOrDefault(rawRight, Vec3(0f, -1f, 0f))
        val trueUp = normalizeOrDefault(right.cross(fwd), Vec3(0f, 0f, 1f))
        synchronized(lock) {
            listenerPos = listener.position
            listenerFwd = fwd
            listenerRight = right
            listenerUp = trueUp
        }
    }

    /**
     * Feeds an optional Android 13+ head-tracking delta quaternion `(qx, qy, qz, qw)` representing
     * head rotation relative to the neutral pose in listener space (`+X` right, `+Y` forward, `+Z` up).
     */
    fun setHeadTrackingRotation(qx: Float, qy: Float, qz: Float, qw: Float) {
        val norm = sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
        if (!norm.isFinite() || norm < 1e-6f) {
            resetHeadTracking()
            return
        }
        val inv = 1f / norm
        synchronized(lock) {
            headQx = qx * inv
            headQy = qy * inv
            headQz = qz * inv
            headQw = qw * inv
            hasHeadRotation = abs(headQw) < 0.999999f
        }
    }

    fun resetHeadTracking() {
        synchronized(lock) {
            headQx = 0f
            headQy = 0f
            headQz = 0f
            headQw = 1f
            hasHeadRotation = false
        }
    }

    /**
     * Updates the target environmental acoustics snapshot (underwater depth, indoor enclosure,
     * room size estimate, and weather precipitation intensity). Transitions ramp smoothly over
     * ~150–300 ms on the audio render thread without clicks or pops.
     */
    fun setAcousticEnvironment(state: AcousticEnvironmentState) {
        val clean = state.sanitized()
        synchronized(lock) {
            targetUnderwater = clean.underwaterDepthFactor
            targetIndoor = clean.indoorEnclosureFactor
            targetRoomSize = clean.roomSizeMeters
            targetWeather = clean.weatherPrecipitationIntensity
        }
    }

    /**
     * Enables or disables environmental acoustics DSP. When disabled, [renderBlock] immediately
     * bypasses all environmental filtering and reverb, returning bit-identical dry binaural output.
     */
    fun setEnvironmentAcousticsEnabled(enabled: Boolean) {
        synchronized(lock) {
            if (environmentAcousticsEnabled != enabled) {
                environmentAcousticsEnabled = enabled
                resetEnvStatePending = true
            }
        }
    }

    /**
     * Starts or replaces a source on [channel] with mono PCM [pcmMono44k] normalized in `[-1, 1]`.
     * When [nonSpatial] is true, the source bypasses 3D ear-space projection, head tracking, ITD,
     * head-shadow filtering, and pinna filtering, mixing identically into both ears with smooth
     * per-block gain ramping. Otherwise, if [pose] is null, falls back to stereo
     * [fallbackLeft]/[fallbackRight] until [updateSourcePose] arrives.
     */
    fun startSource(
        channel: Int,
        pcmMono44k: FloatArray,
        loop: Boolean,
        fallbackLeft: Float,
        fallbackRight: Float,
        pose: SpatialSourcePose? = null,
        nonSpatial: Boolean = false,
    ): Boolean {
        if (pcmMono44k.isEmpty()) return false
        synchronized(lock) {
            // Reuse existing slot for the same channel, otherwise take a free slot,
            // otherwise steal the quietest active slot within activeSourceLimit.
            val limit = activeSourceLimit
            var target: ControlSlot? = null
            for (i in 0 until limit) {
                val s = slots[i]
                if (s.active && s.channel == channel) {
                    target = s
                    break
                }
            }
            if (target == null) {
                for (i in 0 until limit) {
                    val s = slots[i]
                    if (!s.active) {
                        target = s
                        break
                    }
                }
            }
            if (target == null) {
                var quietest = slots[0]
                for (i in 1 until limit) {
                    if (slots[i].targetGain < quietest.targetGain) {
                        quietest = slots[i]
                    }
                }
                target = quietest
            }
            target.resetForStart(nextGeneration++, channel, pcmMono44k, loop, nonSpatial)
            if (nonSpatial) {
                target.applyNonSpatialGain(fallbackLeft, fallbackRight)
            } else if (pose != null) {
                target.applyPose(pose)
            } else {
                target.applyStereoFallback(fallbackLeft, fallbackRight)
            }
            return true
        }
    }

    fun updateSourcePose(channel: Int, pose: SpatialSourcePose) {
        synchronized(lock) {
            for (i in 0 until activeSourceLimit) {
                val s = slots[i]
                if (s.active && s.channel == channel) {
                    if (s.nonSpatial) {
                        s.targetGain = pose.gain.coerceIn(0f, 1f)
                    } else {
                        s.applyPose(pose)
                    }
                    return
                }
            }
        }
    }

    fun updateStereoFallback(channel: Int, left: Float, right: Float) {
        synchronized(lock) {
            for (i in 0 until activeSourceLimit) {
                val s = slots[i]
                if (s.active && s.channel == channel) {
                    if (s.nonSpatial) {
                        s.applyNonSpatialGain(left, right)
                    } else if (!s.hasExplicitPose) {
                        s.applyStereoFallback(left, right)
                    }
                    return
                }
            }
        }
    }

    fun setSourceLoop(channel: Int, loop: Boolean): Boolean {
        synchronized(lock) {
            for (i in 0 until activeSourceLimit) {
                val s = slots[i]
                if (s.active && s.channel == channel) {
                    s.loop = loop
                    return true
                }
            }
        }
        return false
    }

    fun stopSource(channel: Int) {
        synchronized(lock) {
            for (i in 0 until activeSourceLimit) {
                val s = slots[i]
                if (s.active && s.channel == channel) {
                    s.clear()
                    return
                }
            }
        }
    }

    fun stopAll() {
        synchronized(lock) {
            for (s in slots) {
                s.clear()
            }
            resetEnvStatePending = true
        }
    }

    /**
     * Renders [frameCount] stereo frames (up to [BLOCK_FRAMES]) into interleaved [outStereoPcm16]
     * (`length >= frameCount * 2`). Returns the number of active sources mixed into this block.
     *
     * Guaranteed zero heap allocations on the steady-state audio thread.
     */
    fun renderBlock(outStereoPcm16: ShortArray, frameCount: Int = BLOCK_FRAMES): Int {
        require(frameCount in 1..BLOCK_FRAMES) { "frameCount must be in 1..$BLOCK_FRAMES, got $frameCount" }
        require(outStereoPcm16.size >= frameCount * 2) {
            "outStereoPcm16 too small: ${outStereoPcm16.size} < ${frameCount * 2}"
        }

        val floatSamples = frameCount * 2
        for (i in 0 until floatSamples) {
            mixFloatScratch[i] = 0f
        }

        var mixedSources = 0
        var finishedCount = 0
        var wrappedCount = 0
        var hasNonSpatial = false

        val lPos: Vec3
        val lFwd: Vec3
        val lRight: Vec3
        val lUp: Vec3
        val qx: Float
        val qy: Float
        val qz: Float
        val qw: Float
        val applyHead: Boolean
        val snapLimit: Int
        val envEnabled: Boolean
        val tUw: Float
        val tIn: Float
        val tRoom: Float
        val tWx: Float
        val shouldResetEnv: Boolean

        synchronized(lock) {
            lPos = listenerPos
            lFwd = listenerFwd
            lRight = listenerRight
            lUp = listenerUp
            qx = headQx
            qy = headQy
            qz = headQz
            qw = headQw
            applyHead = hasHeadRotation
            envEnabled = environmentAcousticsEnabled
            tUw = targetUnderwater
            tIn = targetIndoor
            tRoom = targetRoomSize
            tWx = targetWeather
            shouldResetEnv = resetEnvStatePending
            resetEnvStatePending = false
            snapLimit = activeSourceLimit

            for (slotIdx in 0 until snapLimit) {
                val slot = slots[slotIdx]
                val snap = blockSnapshots[slotIdx]
                if (slot.active && slot.pcm != null) {
                    snap.copyFrom(slot)
                } else {
                    snap.active = false
                }
            }
        }

        // Per-source 3D ear-space projection and HRTF DSP run strictly outside mixer lock.
        for (slotIdx in 0 until snapLimit) {
            val snap = blockSnapshots[slotIdx]
            if (!snap.active) continue
            val pcm = snap.pcm ?: continue
            mixedSources++

            val renderSlot = acquireRenderSlot(slotIdx, snap.generation)
            val renderResult = if (snap.nonSpatial) {
                if (!hasNonSpatial) {
                    for (i in 0 until floatSamples) {
                        nonSpatialFloatScratch[i] = 0f
                    }
                    hasNonSpatial = true
                }
                renderNonSpatialSlot(renderSlot, pcm, snap.loop, snap.targetGain, frameCount)
            } else {
                val azimuth: Float
                val elevation: Float
                val dist: Float
                if (snap.hasExplicitPose) {
                    val dx = snap.worldPos.x - lPos.x
                    val dy = snap.worldPos.y - lPos.y
                    val dz = snap.worldPos.z - lPos.z
                    dist = sqrt(dx * dx + dy * dy + dz * dz)
                    if (dist > 1e-4f) {
                        var lx = dx * lRight.x + dy * lRight.y + dz * lRight.z
                        var ly = dx * lFwd.x + dy * lFwd.y + dz * lFwd.z
                        var lz = dx * lUp.x + dy * lUp.y + dz * lUp.z
                        if (applyHead) {
                            // Apply inverse head quaternion (-qx, -qy, -qz, qw) to listener-space vector.
                            val rx = -qx
                            val ry = -qy
                            val rz = -qz
                            val tx = 2f * (ry * lz - rz * ly)
                            val ty = 2f * (rz * lx - rx * lz)
                            val tz = 2f * (rx * ly - ry * lx)
                            lx += qw * tx + (ry * tz - rz * ty)
                            ly += qw * ty + (rz * tx - rx * tz)
                            lz += qw * tz + (rx * ty - ry * tx)
                        }
                        var az = atan2(lx, ly)
                        val horiz = hypot(lx, ly)
                        val el = atan2(lz, horiz)
                        if (dist < NEAR_FIELD_METERS) {
                            az *= dist / NEAR_FIELD_METERS
                        }
                        azimuth = az
                        elevation = el
                    } else {
                        azimuth = 0f
                        elevation = 0f
                    }
                } else {
                    azimuth = snap.fallbackAzimuthRad
                    elevation = 0f
                    dist = 1f
                }
                renderSlot(
                    slot = renderSlot,
                    pcm = pcm,
                    loop = snap.loop,
                    targetGain = snap.targetGain,
                    azimuthRad = azimuth,
                    elevationRad = elevation,
                    distanceMeters = dist,
                    targetPitchRatio = snap.targetPitchRatio,
                    frameCount = frameCount,
                )
            }

            snap.pcm = null

            if ((renderResult and RENDER_RESULT_FINISHED) != 0) {
                renderSlot.boundGeneration = 0L
                finishedScratch[finishedCount] = snap.channel
                finishedGenerationsScratch[finishedCount] = snap.generation
                finishedCount++
            } else if ((renderResult and RENDER_RESULT_WRAPPED) != 0) {
                wrappedScratch[wrappedCount] = snap.channel
                wrappedGenerationsScratch[wrappedCount] = snap.generation
                wrappedCount++
            }
        }

        // Commit one-shot completions and validate loop wraps under a brief post-DSP lock,
        // guarding against stale generations if a channel was stopped, evicted, or restarted
        // while DSP ran lock-free.
        var committedFinishedCount = 0
        var committedWrappedCount = 0
        if (finishedCount > 0 || wrappedCount > 0) {
            synchronized(lock) {
                for (i in 0 until finishedCount) {
                    val finishedGen = finishedGenerationsScratch[i]
                    for (slot in slots) {
                        if (slot.active && slot.generation == finishedGen) {
                            slot.clear()
                            finishedScratch[committedFinishedCount++] = finishedScratch[i]
                            break
                        }
                    }
                }
                for (i in 0 until wrappedCount) {
                    val wrappedGen = wrappedGenerationsScratch[i]
                    for (slot in slots) {
                        if (slot.active && slot.loop && slot.generation == wrappedGen) {
                            wrappedScratch[committedWrappedCount++] = wrappedScratch[i]
                            break
                        }
                    }
                }
            }
        }

        // Post-mix environmental acoustics (spatial sources only) outside mixer lock.
        if (shouldResetEnv) {
            resetEnvironmentalDspState(tRoom, releaseReverb = !envEnabled)
        }
        if (envEnabled) {
            applyEnvironmentalDsp(
                frameCount = frameCount,
                targetUw = tUw,
                targetIn = tIn,
                targetRoom = tRoom,
                targetWx = tWx,
            )
        }

        // Mix non-spatial local HUD audio cleanly after environmental DSP so HUD cues stay dry.
        if (hasNonSpatial) {
            for (i in 0 until floatSamples) {
                mixFloatScratch[i] += nonSpatialFloatScratch[i]
            }
        }

        // Soft limiter + float-to-PCM16 conversion outside mixer lock.
        for (i in 0 until floatSamples) {
            val raw = mixFloatScratch[i]
            val safe = if (raw.isFinite()) raw else 0f
            val limited = softLimit(safe)
            val quantized = (limited * 32767f).toInt().coerceIn(-32768, 32767)
            outStereoPcm16[i] = quantized.toShort()
        }

        // Notify completed one-shot channels and wrapped looping channels strictly outside lock.
        if (committedFinishedCount > 0) {
            val callback = onChannelFinished
            for (i in 0 until committedFinishedCount) {
                callback(finishedScratch[i])
            }
        }
        if (committedWrappedCount > 0) {
            val callback = onChannelLoopWrapped
            for (i in 0 until committedWrappedCount) {
                callback(wrappedScratch[i])
            }
        }

        return mixedSources
    }

    /**
     * Resolves the audio-thread-only [RenderSlot] matching [generation] for [slotIdx].
     * If [setActiveSourceLimit] relocated an active source to [slotIdx], swaps the matching
     * [RenderSlot] in-place so delay ring, playback position, and IIR filter history continue
     * without clicks; otherwise resets DSP state for a newly started source incarnation.
     */
    private fun acquireRenderSlot(slotIdx: Int, generation: Long): RenderSlot {
        val current = renderSlots[slotIdx]
        if (current.boundGeneration == generation) {
            return current
        }
        for (j in renderSlots.indices) {
            if (j != slotIdx && renderSlots[j].boundGeneration == generation) {
                val relocated = renderSlots[j]
                renderSlots[j] = current
                renderSlots[slotIdx] = relocated
                return relocated
            }
        }
        current.resetDsp(generation)
        return current
    }

    /**
     * Direct non-spatial mix path for local HUD sources: skips ear-space projection, head tracking,
     * ITD delay, head-shadow filtering, and pinna filtering, applying only smooth per-block gain
     * ramping identically to both stereo channels with zero heap allocations.
     */
    private fun renderNonSpatialSlot(
        slot: RenderSlot,
        pcm: FloatArray,
        loop: Boolean,
        targetGain: Float,
        frameCount: Int,
    ): Int {
        val invFrames = 1f / frameCount.toFloat()
        var curGain = slot.currentGain
        val gainStep = (targetGain - curGain) * invFrames
        var pos = slot.playPos
        val pcmLen = pcm.size
        var result = 0

        for (i in 0 until frameCount) {
            val rawSample: Float
            if (pos < pcmLen) {
                rawSample = pcm[pos]
                pos++
                if (pos >= pcmLen) {
                    if (loop) {
                        pos = 0
                        result = result or RENDER_RESULT_WRAPPED
                    } else {
                        result = result or RENDER_RESULT_FINISHED
                    }
                }
            } else {
                rawSample = 0f
                result = result or RENDER_RESULT_FINISHED
            }

            curGain += gainStep
            val outSample = rawSample * curGain
            val outIdx = i * 2
            nonSpatialFloatScratch[outIdx] += outSample
            nonSpatialFloatScratch[outIdx + 1] += outSample
        }

        slot.playPos = pos
        slot.currentGain = targetGain
        return result
    }

    /**
     * Renders [frameCount] frames of a single [RenderSlot] and accumulates into [mixFloatScratch].
     * Returns a bitmask of [RENDER_RESULT_FINISHED] / [RENDER_RESULT_WRAPPED].
     */
    private fun renderSlot(
        slot: RenderSlot,
        pcm: FloatArray,
        loop: Boolean,
        targetGain: Float,
        azimuthRad: Float,
        elevationRad: Float,
        distanceMeters: Float,
        targetPitchRatio: Float,
        frameCount: Int,
    ): Int {
        val fs = sampleRateHz.toFloat()
        val sinAz = sin(azimuthRad)
        val cosAz = cos(azimuthRad)
        val cosEl = cos(elevationRad)
        val sinEl = sin(elevationRad)

        // 1. Woodworth-Schlosberg ITD (positive => right ear closer, left ear delayed).
        val latSin = (sinAz * cosEl).coerceIn(-1f, 1f)
        val latAngle = asin(latSin)
        val nearScale = if (distanceMeters < NEAR_FIELD_METERS) distanceMeters / NEAR_FIELD_METERS else 1f
        val itdSamples = ((HEAD_RADIUS_M / SPEED_OF_SOUND_MPS) * (latAngle + latSin) * fs * nearScale)
            .coerceIn(-MAX_DELAY_SAMPLES, MAX_DELAY_SAMPLES)
        val targetDelayL = if (itdSamples > 0f) itdSamples else 0f
        val targetDelayR = if (itdSamples < 0f) -itdSamples else 0f

        // 2. Brown-Duda KEMAR head-shadow 1st-order shelf coefficients per ear.
        val k = OMEGA_ZERO / (2f * fs)
        val invOnePlusK = 1f / (1f + k)
        val a1Hs = (k - 1f) * invOnePlusK

        // Ear incidence angles: right ear is at +PI/2 (cos = +sinAz*cosEl), left ear at -PI/2 (cos = -sinAz*cosEl).
        val alphaL = computeHeadShadowAlpha(-latSin)
        val b0HsL = (alphaL + k) * invOnePlusK
        val b1HsL = (k - alphaL) * invOnePlusK

        val alphaR = computeHeadShadowAlpha(latSin)
        val b0HsR = (alphaR + k) * invOnePlusK
        val b1HsR = (k - alphaR) * invOnePlusK

        // Broadband ILD weighting (constant-power-like ipsilateral boost / contralateral attenuation).
        val ildPan = (latSin * nearScale).coerceIn(-1f, 1f)
        val ildL = sqrt(0.5f * (1f - ildPan * 0.72f)) * SQRT2
        val ildR = sqrt(0.5f * (1f + ildPan * 0.72f)) * SQRT2

        // 3. Pinna elevation notch + front-back subtle darkening biquad (shared spectral curve per source).
        val notchFreq = (7200f + 2600f * sinEl).coerceIn(5500f, 10500f)
        val rearFactor = if (cosAz < 0f) -cosAz else 0f // 0 in front, 1 directly behind
        val notchDb = -4.5f - 2.5f * rearFactor
        val aAmp = 10f.pow(notchDb / 40f)
        val w0 = (2.0 * PI * notchFreq / fs).toFloat()
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alphaBq = sinW0 / (2f * PINNA_NOTCH_Q)
        val a0Inv = 1f / (1f + alphaBq / aAmp)
        val b0Pinna = (1f + alphaBq * aAmp) * a0Inv
        val b1Pinna = (-2f * cosW0) * a0Inv
        val b2Pinna = (1f - alphaBq * aAmp) * a0Inv
        val a1Pinna = (-2f * cosW0) * a0Inv
        val a2Pinna = (1f - alphaBq / aAmp) * a0Inv

        // Rear subtle overall presence damping (-1.5 dB directly behind).
        val rearGain = 1f - 0.16f * rearFactor

        // Per-block linear ramp for gain, delay, and Doppler pitch ratio to avoid zipper noise / clicks.
        val invFrames = 1f / frameCount.toFloat()
        var curGain = slot.currentGain
        val gainStep = (targetGain - curGain) * invFrames
        var curDelayL = slot.delayL
        val delayStepL = (targetDelayL - curDelayL) * invFrames
        var curDelayR = slot.delayR
        val delayStepR = (targetDelayR - curDelayR) * invFrames
        val safeTargetPitch = if (targetPitchRatio.isFinite()) {
            targetPitchRatio.coerceIn(SpatialAudio.MIN_PITCH_RATIO, SpatialAudio.MAX_PITCH_RATIO)
        } else {
            1f
        }
        var curPitch = slot.currentPitchRatio
        val pitchStep = (safeTargetPitch - curPitch) * invFrames

        val ring = slot.delayRing
        var writeIdx = slot.delayWriteIdx
        var phase = slot.playPhase
        val pcmLen = pcm.size
        val pcmLenF = pcmLen.toFloat()
        var result = 0

        // Cache filter states in locals for tight inner loop.
        var hsX1L = slot.hsX1L
        var hsY1L = slot.hsY1L
        var hsX1R = slot.hsX1R
        var hsY1R = slot.hsY1R

        var pX1L = slot.pinnaX1L
        var pX2L = slot.pinnaX2L
        var pY1L = slot.pinnaY1L
        var pY2L = slot.pinnaY2L

        var pX1R = slot.pinnaX1R
        var pX2R = slot.pinnaX2R
        var pY1R = slot.pinnaY1R
        var pY2R = slot.pinnaY2R

        for (i in 0 until frameCount) {
            curPitch += pitchStep
            val rawSample: Float
            if (phase < pcmLenF) {
                val idx0 = phase.toInt()
                val frac = phase - idx0.toFloat()
                val s0 = pcm[idx0]
                val idx1 = idx0 + 1
                val s1 = if (idx1 < pcmLen) {
                    pcm[idx1]
                } else if (loop) {
                    pcm[0]
                } else {
                    0f
                }
                rawSample = s0 + (s1 - s0) * frac
                phase += curPitch
                if (phase >= pcmLenF) {
                    if (loop) {
                        phase -= pcmLenF
                        if (phase >= pcmLenF) {
                            phase %= pcmLenF
                        }
                        result = result or RENDER_RESULT_WRAPPED
                    } else {
                        result = result or RENDER_RESULT_FINISHED
                    }
                }
            } else {
                rawSample = 0f
                result = result or RENDER_RESULT_FINISHED
            }

            curGain += gainStep
            curDelayL += delayStepL
            curDelayR += delayStepR

            val scaled = rawSample * curGain * rearGain

            // Write current sample into circular delay ring.
            ring[writeIdx] = scaled

            // Fractional linear-interpolated read for left ear.
            val dIntL = curDelayL.toInt()
            val dFracL = curDelayL - dIntL
            val idxL0 = (writeIdx - dIntL) and DELAY_MASK
            val idxL1 = (idxL0 - 1) and DELAY_MASK
            val delayedL = ring[idxL0] + (ring[idxL1] - ring[idxL0]) * dFracL

            // Fractional linear-interpolated read for right ear.
            val dIntR = curDelayR.toInt()
            val dFracR = curDelayR - dIntR
            val idxR0 = (writeIdx - dIntR) and DELAY_MASK
            val idxR1 = (idxR0 - 1) and DELAY_MASK
            val delayedR = ring[idxR0] + (ring[idxR1] - ring[idxR0]) * dFracR

            writeIdx = (writeIdx + 1) and DELAY_MASK

            // Head-shadow 1st-order shelf filter.
            val hsOutL = b0HsL * delayedL + b1HsL * hsX1L - a1Hs * hsY1L
            hsX1L = delayedL
            hsY1L = hsOutL

            val hsOutR = b0HsR * delayedR + b1HsR * hsX1R - a1Hs * hsY1R
            hsX1R = delayedR
            hsY1R = hsOutR

            // Pinna elevation/front-back biquad filter.
            val outL = b0Pinna * hsOutL + b1Pinna * pX1L + b2Pinna * pX2L - a1Pinna * pY1L - a2Pinna * pY2L
            pX2L = pX1L
            pX1L = hsOutL
            pY2L = pY1L
            pY1L = outL

            val outR = b0Pinna * hsOutR + b1Pinna * pX1R + b2Pinna * pX2R - a1Pinna * pY1R - a2Pinna * pY2R
            pX2R = pX1R
            pX1R = hsOutR
            pY2R = pY1R
            pY1R = outR

            val outIdx = i * 2
            mixFloatScratch[outIdx] += outL * ildL
            mixFloatScratch[outIdx + 1] += outR * ildR
        }

        // Write back updated slot state.
        slot.playPhase = phase
        slot.currentPitchRatio = safeTargetPitch
        slot.delayWriteIdx = writeIdx
        slot.currentGain = targetGain
        slot.delayL = targetDelayL
        slot.delayR = targetDelayR
        slot.hsX1L = hsX1L
        slot.hsY1L = hsY1L
        slot.hsX1R = hsX1R
        slot.hsY1R = hsY1R
        slot.pinnaX1L = pX1L
        slot.pinnaX2L = pX2L
        slot.pinnaY1L = pY1L
        slot.pinnaY2L = pY2L
        slot.pinnaX1R = pX1R
        slot.pinnaX2R = pX2R
        slot.pinnaY1R = pY1R
        slot.pinnaY2R = pY2R

        return result
    }

    private fun resetEnvironmentalDspState(
        roomSize: Float,
        releaseReverb: Boolean,
    ) {
        smoothUnderwater = 0f
        smoothIndoor = 0f
        smoothRoomSize = roomSize
        smoothWeather = 0f
        envReverbTailActive = false
        lpfZ1L = 0f
        lpfZ2L = 0f
        lpfZ1R = 0f
        lpfZ2R = 0f
        if (releaseReverb) {
            reverb = null
        } else {
            reverb?.reset()
        }
    }

    /**
     * Applies smoothed underwater/weather low-pass filtering and lightweight stereo Schroeder/Freeverb
     * indoor room reverb in-place on [mixFloatScratch]. Zero per-block heap allocations.
     */
    private fun applyEnvironmentalDsp(
        frameCount: Int,
        targetUw: Float,
        targetIn: Float,
        targetRoom: Float,
        targetWx: Float,
    ) {
        val blockDurationSec = frameCount.toFloat() / sampleRateHz.toFloat()
        val alpha = (1f - exp(-blockDurationSec / ENV_SMOOTH_TAU_SEC)).coerceIn(0f, 1f)

        val prevUw = smoothUnderwater
        val prevIn = smoothIndoor
        val prevWx = smoothWeather

        val nextUw = snapNearZero(prevUw + (targetUw - prevUw) * alpha)
        val nextIn = snapNearZero(prevIn + (targetIn - prevIn) * alpha)
        val nextRoom = smoothRoomSize + (targetRoom - smoothRoomSize) * alpha
        val nextWx = snapNearZero(prevWx + (targetWx - prevWx) * alpha)

        smoothUnderwater = nextUw
        smoothIndoor = nextIn
        smoothRoomSize = nextRoom
        smoothWeather = nextWx

        val lpfActive = prevUw > ENV_EPSILON || nextUw > ENV_EPSILON || prevWx > ENV_EPSILON || nextWx > ENV_EPSILON
        val reverbWanted = prevIn > ENV_EPSILON || nextIn > ENV_EPSILON || envReverbTailActive

        if (!lpfActive && !reverbWanted) {
            return
        }

        val invFrames = 1f / frameCount.toFloat()

        // 1. Smoothed post-mix low-pass biquad (underwater muffling + outdoor storm air absorption).
        if (lpfActive) {
            val cutoffHz = computeLowPassCutoffHz(
                underwaterDepth = nextUw,
                weatherIntensity = nextWx,
                indoorEnclosure = nextIn,
            )
            val q = computeLowPassQ(nextUw)
            val w0 = (2.0 * PI * cutoffHz / sampleRateHz.toDouble()).toFloat()
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alphaBq = sinW0 / (2f * q)
            val a0Inv = 1f / (1f + alphaBq)
            val b0 = ((1f - cosW0) * 0.5f) * a0Inv
            val b1 = (1f - cosW0) * a0Inv
            val b2 = b0
            val a1 = (-2f * cosW0) * a0Inv
            val a2 = (1f - alphaBq) * a0Inv

            val startBlend = min(1f, max(prevUw, prevWx) / LPF_BLEND_RAMP_THRESHOLD)
            val endBlend = min(1f, max(nextUw, nextWx) / LPF_BLEND_RAMP_THRESHOLD)
            var blend = startBlend
            val blendStep = (endBlend - startBlend) * invFrames

            var z1L = lpfZ1L
            var z2L = lpfZ2L
            var z1R = lpfZ1R
            var z2R = lpfZ2R

            for (i in 0 until frameCount) {
                blend += blendStep
                val idx = i * 2
                val xL = sanitizeSample(mixFloatScratch[idx])
                val xR = sanitizeSample(mixFloatScratch[idx + 1])

                val yL = b0 * xL + z1L
                z1L = flushDenormal(b1 * xL - a1 * yL + z2L)
                z2L = flushDenormal(b2 * xL - a2 * yL)

                val yR = b0 * xR + z1R
                z1R = flushDenormal(b1 * xR - a1 * yR + z2R)
                z2R = flushDenormal(b2 * xR - a2 * yR)

                val clampedBlend = blend.coerceIn(0f, 1f)
                mixFloatScratch[idx] = xL + (yL - xL) * clampedBlend
                mixFloatScratch[idx + 1] = xR + (yR - xR) * clampedBlend
            }

            lpfZ1L = if (z1L.isFinite()) z1L else 0f
            lpfZ2L = if (z2L.isFinite()) z2L else 0f
            lpfZ1R = if (z1R.isFinite()) z1R else 0f
            lpfZ2R = if (z2R.isFinite()) z2R else 0f
        } else {
            lpfZ1L = 0f
            lpfZ2L = 0f
            lpfZ1R = 0f
            lpfZ2R = 0f
        }

        // 2. Lightweight stereo Schroeder/Freeverb-style indoor room reverb tail.
        if (reverbWanted) {
            val activeReverb = reverb ?: StereoSchroederReverb(sampleRateHz).also { reverb = it }
            val roomNorm = (
                (nextRoom - AcousticEnvironmentState.MIN_ROOM_SIZE_METERS) /
                    (AcousticEnvironmentState.MAX_ROOM_SIZE_METERS - AcousticEnvironmentState.MIN_ROOM_SIZE_METERS)
                ).coerceIn(0f, 1f)
            val feedback = (REVERB_MIN_FEEDBACK + (REVERB_MAX_FEEDBACK - REVERB_MIN_FEEDBACK) * roomNorm)
                .coerceIn(REVERB_MIN_FEEDBACK, REVERB_MAX_FEEDBACK)
            val damp1 = (0.25f + 0.35f * nextUw + 0.15f * (1f - roomNorm)).coerceIn(0.15f, 0.75f)
            val damp2 = 1f - damp1

            val startWet = (prevIn * (1f - 0.65f * prevUw) * REVERB_MAX_WET_MIX).coerceIn(0f, REVERB_MAX_WET_MIX)
            val endWet = (nextIn * (1f - 0.65f * nextUw) * REVERB_MAX_WET_MIX).coerceIn(0f, REVERB_MAX_WET_MIX)
            val wetStep = (endWet - startWet) * invFrames

            val stillAudible = activeReverb.processBlock(
                stereoInterleaved = mixFloatScratch,
                frameCount = frameCount,
                feedback = feedback,
                damp1 = damp1,
                damp2 = damp2,
                startWet = startWet,
                wetStep = wetStep,
            )
            envReverbTailActive = stillAudible || nextIn > ENV_EPSILON
        }
    }

    /**
     * Deterministic low-pass cutoff calculation combining underwater submersion and outdoor
     * weather air absorption. Exposed internally for unit testing.
     */
    internal fun computeLowPassCutoffHz(
        underwaterDepth: Float,
        weatherIntensity: Float,
        indoorEnclosure: Float,
    ): Float {
        val uw = if (underwaterDepth.isFinite()) underwaterDepth.coerceIn(0f, 1f) else 0f
        val wx = if (weatherIntensity.isFinite()) weatherIntensity.coerceIn(0f, 1f) else 0f
        val indoor = if (indoorEnclosure.isFinite()) indoorEnclosure.coerceIn(0f, 1f) else 0f
        val maxCutoff = min(ENV_MAX_CUTOFF_HZ, sampleRateHz * 0.42f)

        val uwCutoff = if (uw > ENV_EPSILON) {
            maxCutoff * (UNDERWATER_DEEP_CUTOFF_HZ / maxCutoff).pow(sqrt(uw))
        } else {
            maxCutoff
        }

        // Entering an enclosed room attenuates outdoor storm high-frequency air damping.
        val effectiveWeather = wx * (1f - indoor * 0.75f)
        val wxCutoff = if (effectiveWeather > ENV_EPSILON) {
            maxCutoff * (WEATHER_MAX_DAMPING_CUTOFF_HZ / maxCutoff).pow(effectiveWeather)
        } else {
            maxCutoff
        }

        return min(uwCutoff, wxCutoff).coerceIn(ENV_MIN_CUTOFF_HZ, maxCutoff)
    }

    private fun computeLowPassQ(underwaterDepth: Float): Float {
        val uw = if (underwaterDepth.isFinite()) underwaterDepth.coerceIn(0f, 1f) else 0f
        return BUTTERWORTH_Q + 0.45f * uw
    }

    private fun snapNearZero(value: Float): Float = if (abs(value) < ENV_EPSILON) 0f else value

    private fun sanitizeSample(value: Float): Float = if (value.isFinite()) value else 0f

    private fun computeHeadShadowAlpha(cosIncidenceToEar: Float): Float {
        // Angle in [0, PI] from the ear's outward normal (0 = directly on that ear's side, PI = opposite ear).
        val theta = acos(cosIncidenceToEar.coerceIn(-1f, 1f))
        val clamped = min(theta, HEAD_SHADOW_THETA_MIN_RAD)
        val halfMin = HEAD_SHADOW_ALPHA_MIN * 0.5f
        return (1f + halfMin) + (1f - halfMin) * cos(clamped * (PI.toFloat() / HEAD_SHADOW_THETA_MIN_RAD))
    }

    private fun softLimit(x: Float): Float {
        val ax = abs(x)
        if (ax <= LIMITER_THRESHOLD) return x
        val excess = (ax - LIMITER_THRESHOLD) / (1f - LIMITER_THRESHOLD)
        val compressed = LIMITER_THRESHOLD + (1f - LIMITER_THRESHOLD) * tanh(excess)
        return if (x >= 0f) compressed else -compressed
    }

    private fun normalizeOrDefault(v: Vec3, fallback: Vec3): Vec3 {
        val len = v.length()
        return if (len > 1e-6f && len.isFinite()) v * (1f / len) else fallback
    }

    /** Lock-guarded control metadata for a single mixer slot. */
    private class ControlSlot {
        var active = false
        var generation = 0L
        var channel = 0
        var pcm: FloatArray? = null
        var loop = false
        var hasExplicitPose = false
        var nonSpatial = false
        var worldPos = Vec3.ZERO
        var targetGain = 0f
        var targetPitchRatio = 1f
        var fallbackAzimuthRad = 0f

        fun resetForStart(gen: Long, ch: Int, buffer: FloatArray, isLoop: Boolean, isNonSpatial: Boolean) {
            active = true
            generation = gen
            channel = ch
            pcm = buffer
            loop = isLoop
            hasExplicitPose = false
            nonSpatial = isNonSpatial
            worldPos = Vec3.ZERO
            targetGain = 0f
            targetPitchRatio = 1f
            fallbackAzimuthRad = 0f
        }

        fun applyPose(pose: SpatialSourcePose) {
            hasExplicitPose = true
            worldPos = pose.position
            targetGain = pose.gain.coerceIn(0f, 1f)
            targetPitchRatio = if (pose.pitchRatio.isFinite()) {
                pose.pitchRatio.coerceIn(SpatialAudio.MIN_PITCH_RATIO, SpatialAudio.MAX_PITCH_RATIO)
            } else {
                1f
            }
        }

        fun applyNonSpatialGain(left: Float, right: Float) {
            val l = left.coerceIn(0f, 1f)
            val r = right.coerceIn(0f, 1f)
            targetGain = ((l + r) * 0.5f).coerceIn(0f, 1f)
            targetPitchRatio = 1f
        }

        fun applyStereoFallback(left: Float, right: Float) {
            val l = left.coerceIn(0f, 1f)
            val r = right.coerceIn(0f, 1f)
            val sum = l + r
            targetGain = if (sum > 1e-6f) sqrt(0.5f * (l * l + r * r)).coerceIn(0f, 1f) else 0f
            val pan = if (sum > 1e-6f) ((r - l) / sum).coerceIn(-1f, 1f) else 0f
            fallbackAzimuthRad = pan * (PI.toFloat() * 0.5f)
            targetPitchRatio = 1f
        }

        fun clear() {
            active = false
            generation = 0L
            channel = 0
            pcm = null
            loop = false
            hasExplicitPose = false
            nonSpatial = false
            worldPos = Vec3.ZERO
            targetGain = 0f
            targetPitchRatio = 1f
            fallbackAzimuthRad = 0f
        }
    }

    /** Pre-allocated per-block snapshot of a [ControlSlot] copied under [lock] with zero allocations. */
    private class BlockSlotSnapshot {
        var active = false
        var generation = 0L
        var channel = 0
        var pcm: FloatArray? = null
        var loop = false
        var hasExplicitPose = false
        var nonSpatial = false
        var worldPos = Vec3.ZERO
        var targetGain = 0f
        var targetPitchRatio = 1f
        var fallbackAzimuthRad = 0f

        fun copyFrom(slot: ControlSlot) {
            active = slot.active
            generation = slot.generation
            channel = slot.channel
            pcm = slot.pcm
            loop = slot.loop
            hasExplicitPose = slot.hasExplicitPose
            nonSpatial = slot.nonSpatial
            worldPos = slot.worldPos
            targetGain = slot.targetGain
            targetPitchRatio = slot.targetPitchRatio
            fallbackAzimuthRad = slot.fallbackAzimuthRad
        }
    }

    /** Audio-thread-only DSP state for a single active source incarnation, bound by [boundGeneration]. */
    private class RenderSlot {
        var boundGeneration = 0L
        var playPos = 0
        var playPhase = 0f
        var currentGain = 0f
        var currentPitchRatio = 1f

        var delayL = 0f
        var delayR = 0f
        val delayRing = FloatArray(DELAY_RING_SIZE)
        var delayWriteIdx = 0

        // Brown-Duda 1st-order head-shadow filter state per ear.
        var hsX1L = 0f
        var hsY1L = 0f
        var hsX1R = 0f
        var hsY1R = 0f

        // Pinna biquad filter state per ear.
        var pinnaX1L = 0f
        var pinnaX2L = 0f
        var pinnaY1L = 0f
        var pinnaY2L = 0f
        var pinnaX1R = 0f
        var pinnaX2R = 0f
        var pinnaY1R = 0f
        var pinnaY2R = 0f

        fun resetDsp(generation: Long) {
            boundGeneration = generation
            playPos = 0
            playPhase = 0f
            currentGain = 0f
            currentPitchRatio = 1f
            delayL = 0f
            delayR = 0f
            delayWriteIdx = 0
            for (i in delayRing.indices) delayRing[i] = 0f
            hsX1L = 0f
            hsY1L = 0f
            hsX1R = 0f
            hsY1R = 0f
            pinnaX1L = 0f
            pinnaX2L = 0f
            pinnaY1L = 0f
            pinnaY2L = 0f
            pinnaX1R = 0f
            pinnaX2R = 0f
            pinnaY1R = 0f
            pinnaY2R = 0f
        }
    }

    private class CombFilter(size: Int) {
        private val buffer = FloatArray(size)
        private var index = 0
        private var filterStore = 0f

        fun process(input: Float, feedback: Float, damp1: Float, damp2: Float): Float {
            val output = buffer[index]
            filterStore = flushDenormal(output * damp2 + filterStore * damp1)
            val next = (input + filterStore * feedback).coerceIn(-REVERB_STATE_LIMIT, REVERB_STATE_LIMIT)
            buffer[index] = flushDenormal(next)
            var nextIdx = index + 1
            if (nextIdx >= buffer.size) nextIdx = 0
            index = nextIdx
            return output
        }

        fun reset() {
            for (i in buffer.indices) buffer[i] = 0f
            index = 0
            filterStore = 0f
        }
    }

    private class AllPassFilter(size: Int) {
        private val buffer = FloatArray(size)
        private var index = 0

        fun process(input: Float): Float {
            val bufOut = buffer[index]
            val output = -input + bufOut
            val next = (input + bufOut * ALLPASS_FEEDBACK).coerceIn(-REVERB_STATE_LIMIT, REVERB_STATE_LIMIT)
            buffer[index] = flushDenormal(next)
            var nextIdx = index + 1
            if (nextIdx >= buffer.size) nextIdx = 0
            index = nextIdx
            return output
        }

        fun reset() {
            for (i in buffer.indices) buffer[i] = 0f
            index = 0
        }
    }

    /**
     * Lightweight stereo Schroeder/Freeverb-style reverb (4 damped comb filters + 2 series all-pass
     * filters per channel with stereo delay spread). Pre-allocated on mixer init; zero allocations
     * during [processBlock].
     */
    private class StereoSchroederReverb(sampleRateHz: Int) {
        private val scale = sampleRateHz.toDouble() / SAMPLE_RATE_HZ.toDouble()
        private val combsL = Array(COMB_TUNING_L.size) { i ->
            CombFilter((COMB_TUNING_L[i] * scale).roundToInt().coerceAtLeast(16))
        }
        private val combsR = Array(COMB_TUNING_R.size) { i ->
            CombFilter((COMB_TUNING_R[i] * scale).roundToInt().coerceAtLeast(16))
        }
        private val allPassL = Array(ALLPASS_TUNING_L.size) { i ->
            AllPassFilter((ALLPASS_TUNING_L[i] * scale).roundToInt().coerceAtLeast(8))
        }
        private val allPassR = Array(ALLPASS_TUNING_R.size) { i ->
            AllPassFilter((ALLPASS_TUNING_R[i] * scale).roundToInt().coerceAtLeast(8))
        }

        fun processBlock(
            stereoInterleaved: FloatArray,
            frameCount: Int,
            feedback: Float,
            damp1: Float,
            damp2: Float,
            startWet: Float,
            wetStep: Float,
        ): Boolean {
            var wet = startWet
            var maxWetAbs = 0f

            for (i in 0 until frameCount) {
                wet += wetStep
                val curWet = wet.coerceIn(0f, REVERB_MAX_WET_MIX)
                val curDry = 1f - 0.15f * curWet

                val idx = i * 2
                val dryL = stereoInterleaved[idx]
                val dryR = stereoInterleaved[idx + 1]
                val safeL = if (dryL.isFinite()) dryL else 0f
                val safeR = if (dryR.isFinite()) dryR else 0f

                // Cross-coupled stereo input so panned sources excite natural room reflections in both ears.
                val inL = (safeL * 0.7f + safeR * 0.3f) * REVERB_INPUT_GAIN
                val inR = (safeR * 0.7f + safeL * 0.3f) * REVERB_INPUT_GAIN

                var sumL = 0f
                var sumR = 0f
                for (c in 0 until combsL.size) {
                    sumL += combsL[c].process(inL, feedback, damp1, damp2)
                    sumR += combsR[c].process(inR, feedback, damp1, damp2)
                }

                var outL = sumL
                var outR = sumR
                for (a in 0 until allPassL.size) {
                    outL = allPassL[a].process(outL)
                    outR = allPassR[a].process(outR)
                }

                val absL = abs(outL)
                val absR = abs(outR)
                if (absL > maxWetAbs) maxWetAbs = absL
                if (absR > maxWetAbs) maxWetAbs = absR

                stereoInterleaved[idx] = safeL * curDry + outL * curWet
                stereoInterleaved[idx + 1] = safeR * curDry + outR * curWet
            }

            return maxWetAbs > REVERB_SILENCE_THRESHOLD
        }

        fun reset() {
            for (c in combsL) c.reset()
            for (c in combsR) c.reset()
            for (a in allPassL) a.reset()
            for (a in allPassR) a.reset()
        }
    }

    companion object {
        const val SAMPLE_RATE_HZ = 44_100
        const val MAX_SOURCES = 16
        const val BLOCK_FRAMES = 256

        private const val RENDER_RESULT_FINISHED = 1
        private const val RENDER_RESULT_WRAPPED = 2

        private const val DELAY_RING_SIZE = 64
        private const val DELAY_MASK = DELAY_RING_SIZE - 1
        private const val MAX_DELAY_SAMPLES = 48f

        // MIT KEMAR standard head radius and speed of sound.
        private const val HEAD_RADIUS_M = 0.0875f
        private const val SPEED_OF_SOUND_MPS = 343f
        private const val OMEGA_ZERO = SPEED_OF_SOUND_MPS / HEAD_RADIUS_M // ~3920 rad/s

        // Brown & Duda (1998) structural head-shadow parameters.
        private const val HEAD_SHADOW_ALPHA_MIN = 0.1f
        private const val HEAD_SHADOW_THETA_MIN_RAD = (150.0 * PI / 180.0).toFloat()

        private const val PINNA_NOTCH_Q = 3.5f
        private const val NEAR_FIELD_METERS = 0.5f
        private const val LIMITER_THRESHOLD = 0.85f
        private val SQRT2 = sqrt(2f)

        // Environmental DSP smoothing and filter constants.
        private const val ENV_SMOOTH_TAU_SEC = 0.085f // ~170-255 ms settling window
        private const val ENV_EPSILON = 1e-4f
        private const val LPF_BLEND_RAMP_THRESHOLD = 0.05f
        private const val ENV_MIN_CUTOFF_HZ = 500f
        private const val ENV_MAX_CUTOFF_HZ = 18_000f
        private const val UNDERWATER_DEEP_CUTOFF_HZ = 650f
        private const val WEATHER_MAX_DAMPING_CUTOFF_HZ = 4_200f
        private const val BUTTERWORTH_Q = 0.70710677f

        // Lightweight stereo Schroeder/Freeverb tuning (at 44.1 kHz, +23-sample stereo spread).
        private val COMB_TUNING_L = intArrayOf(1116, 1188, 1277, 1356)
        private val COMB_TUNING_R = intArrayOf(1139, 1211, 1300, 1379)
        private val ALLPASS_TUNING_L = intArrayOf(556, 441)
        private val ALLPASS_TUNING_R = intArrayOf(579, 464)
        private const val ALLPASS_FEEDBACK = 0.5f
        private const val REVERB_INPUT_GAIN = 0.22f
        private const val REVERB_MIN_FEEDBACK = 0.58f
        private const val REVERB_MAX_FEEDBACK = 0.84f
        private const val REVERB_MAX_WET_MIX = 0.38f
        private const val REVERB_STATE_LIMIT = 4.0f
        private const val REVERB_SILENCE_THRESHOLD = 1e-5f
        private const val DENORMAL_THRESHOLD = 1e-20f

        private fun flushDenormal(value: Float): Float = if (abs(value) < DENORMAL_THRESHOLD) 0f else value
    }
}
