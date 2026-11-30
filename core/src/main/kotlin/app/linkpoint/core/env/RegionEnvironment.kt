package app.linkpoint.core.env

/** Sky, water and derived light at one moment. */
class EnvSample(
    val sky: Sky, val water: Water, val state: SkyState, val estimated: Boolean,
    /**
     * The next water frame and the blend factor between it and [water]: texture fields cannot
     * lerp, so the water shader samples the current normal map ([water].normalMap) and the next
     * ([waterNext].normalMap) and mixes by [waterBlend] — the viewer's BUMP_MAP / BUMP_MAP2 +
     * blend_factor pairing. [waterNext] is [water] and [waterBlend] is 0 when there is no day
     * cycle or no bracket (single frame).
     */
    val waterNext: Water = water, val waterBlend: Double = 0.0,
    /**
     * The next sky frame and the blend factor between it and [sky]: texture
     * fields cannot lerp, so the cloud shader samples the current noise
     * texture ([sky].cloudId) and the next ([skyNext].cloudId) and mixes by
     * [skyBlend] — the viewer's two-noise-texture + blend_factor pairing
     * (LLDrawPoolWLSky, cf58687). [skyNext] is [sky] and [skyBlend] is 0 when
     * there is no day cycle or no bracket (single frame).
     */
    val skyNext: Sky = sky, val skyBlend: Double = 0.0,
) {
    /** Direction towards the light that lights surfaces (sun by day, moon at night). */
    val lightDirection get() = state.lightDirection
    val lightColor get() = if (state.sunUp) state.sunDiffuse else state.moonDiffuse
    val ambientColor get() = if (state.sunUp) state.sunAmbient else state.moonAmbient
    /**
     * Pre-scaled irradiance SH (FloatArray(27), Filament IndirectLight order) derived from the
     * resolved sky by [DynamicSH] — the dynamic-sky splice of Lumiya P3 session 31. Follows
     * the day cycle; the app side rebuilds its IndirectLight from this when it changes.
     * Computed once per sample (~40k flops); the reflections cubemap and skybox are
     * regenerated from the same sky by [DynamicCubemap] (step 3 of the splice).
     */
    val shIrradiance: FloatArray = DynamicSH.computeSH(sky, state)
}

/**
 * The region's environment: the day cycle the simulator sent (EEP), or, until it has, the
 * bundled Windlight presets at an estimated time of day ([estimated] is true then).
 */
class RegionEnvironment(private val cycle: Map<String, Any?>?, private val dayLength: Double, private val dayOffset: Double) {
    val estimated: Boolean get() = cycle == null

    fun sample(nowSeconds: Double): EnvSample {
        if (cycle == null) {
            val hour = Windlight.estimatedSunHour((nowSeconds * 1000).toLong())
            val (sky, sun) = Windlight.sky(hour)
            val state = Env.skyState(sky, sun, doubleArrayOf(-sun[0], -sun[1], -sun[2]))
            return EnvSample(sky, Env.DEFAULT_WATER, state, true)
        }
        val f = Env.dayFraction(nowSeconds, dayLength, dayOffset)
        val sky = Env.skyAt(cycle, f)
        // The pair is the same bracket skyAt blends — but skyAt returns the BLENDED
        // sky, while the pair carries the two raw frames (the next frame's cloud id
        // is what the bind needs; the scalars always come from the blended sky).
        val (_, skyNext, skyBlend) = Env.skyPair(cycle, f)
        val (water, waterNext, blend) = Env.waterPair(cycle, f)
        return EnvSample(sky, Env.waterAt(cycle, f), Env.skyState(sky), false, waterNext, blend, skyNext, skyBlend)
    }

    companion object {
        /** Used before the region has answered. */
        val FALLBACK = RegionEnvironment(null, 14400.0, 0.0)

        /** Parse an ExtEnvironment capability response. Returns null if it carries no day cycle. */
        fun fromLlsd(root: Map<String, Any?>?): RegionEnvironment? {
            @Suppress("UNCHECKED_CAST")
            val env = (root?.get("environment") as? Map<String, Any?>) ?: root ?: return null
            @Suppress("UNCHECKED_CAST")
            val cycle = env["day_cycle"] as? Map<String, Any?> ?: return null
            val length = (env["day_length"] as? Number)?.toDouble() ?: 14400.0
            // The viewer's default day offset (LLSettingsDayCycle DEFAULT_DAYOFFSET,
            // llsettingsdaycycle.cpp:107-113) is 57600 s (+16 h == -8 h SLT); no effect at the
            // 14400 s default day length, since 57600 is an exact multiple of it.
            val offset = (env["day_offset"] as? Number)?.toDouble() ?: 57600.0
            return RegionEnvironment(cycle, length, offset)
        }
    }
}
