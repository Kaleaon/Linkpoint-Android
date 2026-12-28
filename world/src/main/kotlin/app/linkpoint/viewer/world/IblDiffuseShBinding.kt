package app.linkpoint.viewer.world

import kotlin.math.abs

/**
 * Pure-Kotlin parameter binding and dirty-tracking state for 2-band diffuse spherical harmonics
 * irradiance uniforms (`uIblDiffuseSh0` through `uIblDiffuseSh3`) on lit prim and planar mirror
 * materials.
 *
 * When local box reflection probes or planar mirrors suppress Filament's built-in infinite-distance
 * IBL via `material.ambientOcclusion`, the fragment shader restores the suppressed dielectric
 * diffuse IBL fraction from these four `float3` vectors (pre-multiplied on the CPU by
 * `IndirectLight.intensity * PI`).
 */
internal object IblDiffuseShBindingLogic {
    const val PARAM_SH0 = "uIblDiffuseSh0"
    const val PARAM_SH1 = "uIblDiffuseSh1"
    const val PARAM_SH2 = "uIblDiffuseSh2"
    const val PARAM_SH3 = "uIblDiffuseSh3"
    const val COEFF_COUNT = 12

    data class IblDiffuseShParamCaps(
        val hasSh0: Boolean,
        val hasSh1: Boolean,
        val hasSh2: Boolean,
        val hasSh3: Boolean,
    ) {
        val hasDiffuseShParams: Boolean
            get() = hasSh0 && hasSh1 && hasSh2 && hasSh3

        companion object {
            inline fun resolve(hasParameter: (String) -> Boolean): IblDiffuseShParamCaps = IblDiffuseShParamCaps(
                hasSh0 = hasParameter(PARAM_SH0),
                hasSh1 = hasParameter(PARAM_SH1),
                hasSh2 = hasParameter(PARAM_SH2),
                hasSh3 = hasParameter(PARAM_SH3),
            )
        }
    }

    inline fun applyIblDiffuseShParams(
        coeffs: FloatArray,
        caps: IblDiffuseShParamCaps,
        setFloat3: (String, Float, Float, Float) -> Unit,
    ) {
        if (!caps.hasDiffuseShParams) return
        val s0x = coeffs.getOrElse(0) { 0f }
        val s0y = coeffs.getOrElse(1) { 0f }
        val s0z = coeffs.getOrElse(2) { 0f }
        val s1x = coeffs.getOrElse(3) { 0f }
        val s1y = coeffs.getOrElse(4) { 0f }
        val s1z = coeffs.getOrElse(5) { 0f }
        val s2x = coeffs.getOrElse(6) { 0f }
        val s2y = coeffs.getOrElse(7) { 0f }
        val s2z = coeffs.getOrElse(8) { 0f }
        val s3x = coeffs.getOrElse(9) { 0f }
        val s3y = coeffs.getOrElse(10) { 0f }
        val s3z = coeffs.getOrElse(11) { 0f }
        setFloat3(PARAM_SH0, s0x, s0y, s0z)
        setFloat3(PARAM_SH1, s1x, s1y, s1z)
        setFloat3(PARAM_SH2, s2x, s2y, s2z)
        setFloat3(PARAM_SH3, s3x, s3y, s3z)
    }

    /**
     * Resolves the initial 2-band diffuse SH array for a newly created lit instance: uses the
     * enclosing probe bucket's bound diffuse SH when available, otherwise falls back to the
     * global [globalState] coefficients when ready.
     */
    fun resolveInitialDiffuseSh(
        localProbeId: Long,
        bucketDiffuseSh: FloatArray?,
        globalState: IblDiffuseShBindingState,
    ): FloatArray? {
        if (localProbeId != 0L && bucketDiffuseSh != null) {
            return bucketDiffuseSh
        }
        return if (globalState.ready) globalState.coeffs else null
    }

    /**
     * Updates [globalState] with [sh12] and broadcasts global diffuse SH to all alive unbucketed
     * lit prim instances, pending-SH bucket instances, and planar mirror instances while skipping
     * lit prim instances whose active box probe bucket already binds per-probe diffuse SH.
     */
    inline fun <MI> broadcastGlobalDiffuseSh(
        sh12: FloatArray,
        globalState: IblDiffuseShBindingState,
        forEachActiveLitPrim: ((MI) -> Unit) -> Unit,
        forEachMirror: ((MI) -> Unit) -> Unit,
        crossinline isInstanceAlive: (MI) -> Boolean,
        crossinline hasPerProbeDiffuseSh: (MI) -> Boolean,
        crossinline applyGlobalToInstance: (MI) -> Unit,
    ): Boolean {
        if (!globalState.updateIfChanged(sh12)) return false
        forEachActiveLitPrim { mi ->
            if (isInstanceAlive(mi) && !hasPerProbeDiffuseSh(mi)) {
                applyGlobalToInstance(mi)
            }
        }
        forEachMirror { mi ->
            if (isInstanceAlive(mi)) {
                applyGlobalToInstance(mi)
            }
        }
        return true
    }
}

internal class IblDiffuseShBindingState {
    private val stored = FloatArray(IblDiffuseShBindingLogic.COEFF_COUNT)

    var ready: Boolean = false
        private set

    val coeffs: FloatArray get() = stored

    fun updateIfChanged(sh12: FloatArray, epsilon: Float = 1e-4f): Boolean {
        var changed = !ready
        for (i in 0 until IblDiffuseShBindingLogic.COEFF_COUNT) {
            val raw = if (i < sh12.size) sh12[i] else 0f
            val sanitized = if (raw.isFinite()) raw else 0f
            if (!changed && abs(stored[i] - sanitized) >= epsilon) {
                changed = true
            }
        }
        if (!changed) return false
        for (i in 0 until IblDiffuseShBindingLogic.COEFF_COUNT) {
            val raw = if (i < sh12.size) sh12[i] else 0f
            stored[i] = if (raw.isFinite()) raw else 0f
        }
        ready = true
        return true
    }

    fun reset() {
        stored.fill(0f)
        ready = false
    }
}
