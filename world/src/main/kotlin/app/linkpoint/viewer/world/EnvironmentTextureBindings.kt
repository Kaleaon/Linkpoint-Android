package app.linkpoint.viewer.world

import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.resolveCloudBind
import app.linkpoint.core.env.resolveHaloRainbowBind
import app.linkpoint.core.env.resolveStarBind
import app.linkpoint.core.env.resolveSunMoonBind
import app.linkpoint.core.env.starAlpha
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Texture
import java.util.UUID

internal fun EnvironmentRenderer.bindCloudNoise(s: EnvSample) {
    if (!skyLayerVisible || !cloudsAndStarsVisible) {
        if (cloudInScene && cloudEntity != 0) {
            scene.remove(cloudEntity)
            cloudInScene = false
        }
        return
    }
    val curFetched = gpuTextures.get(s.sky.cloudId)
    val nxt = if (s.skyNext.cloudId != s.sky.cloudId) gpuTextures.get(s.skyNext.cloudId) else curFetched
    val cur = if (s.skyNext.cloudId != s.sky.cloudId) gpuTextures.peekResident(s.sky.cloudId) else nxt
    val bind = resolveCloudBind(s.sky.cloudId, s.skyNext.cloudId, cur != null, nxt != null, s.sky.cloudScrollRate, s.skyBlend)
    if (bind.bind) {
        if (!cloudInScene) {
            scene.addEntity(cloudEntity)
            cloudInScene = true
        }
        val curTex = cur!!.texture
        val nxtTex = (nxt ?: cur).texture
        if (appliedCloudNoise != bind.currentId || appliedCloudNoiseTex !== curTex) {
            cloudMi.setParameter("uCloudNoise", curTex, materials.sampler)
            appliedCloudNoise = bind.currentId
            appliedCloudNoiseTex = curTex
        }
        if (appliedCloudNoiseNext != bind.nextId || appliedCloudNoiseNextTex !== nxtTex) {
            cloudMi.setParameter("uCloudNoiseNext", nxtTex, materials.sampler)
            appliedCloudNoiseNext = bind.nextId
            appliedCloudNoiseNextTex = nxtTex
        }
        if (appliedCloudBlend != bind.blendFactor) {
            cloudMi.setParameter("uBlendFactor", bind.blendFactor.toFloat())
            appliedCloudBlend = bind.blendFactor
        }
    } else if (cloudInScene) {
        scene.remove(cloudEntity)
        cloudMi.setParameter("uCloudNoise", materials.white, materials.sampler)
        cloudMi.setParameter("uCloudNoiseNext", materials.white, materials.sampler)
        cloudInScene = false
        appliedCloudNoise = null
        appliedCloudNoiseTex = null
        appliedCloudNoiseNext = null
        appliedCloudNoiseNextTex = null
        appliedCloudBlend = -1.0
    }
}

/**
 * Fetch + bind the bloom textures for the star field (design §6, stars —
 * fetch + bind, session 211). Runs at most once per second
 * (syncEnvironment's throttle); [GpuTextures.get] returns null while a map
 * is still downloading or has failed, and retries on the next sync, like
 * the refreshTextures pattern — a failed map retries every sync, no
 * back-off built. The bind itself follows [resolveStarBind]: the current
 * map must be uploaded and `star_alpha` must clear 0.001 before the field
 * turns on, and while the next map is still downloading the current map is
 * bound to both slots. Applied ids are tracked so a bind re-issues only
 * when the bound id moves; a move to a not-yet-downloaded current map, or
 * a day sky (star_brightness near 0), takes the renderable back out of
 * the scene until it lands. The per-sync uniforms ride here too:
 * `uCustomAlpha` is the blended sky's `star_brightness / 500`
 * (renderStarsDeferred `:230`), `uStarTime` is the elapsed seconds the
 * twinkle runs on, and `uStarAngle` is the slow Z rotation
 * (`gFrameTimeSeconds * 0.01`, `:267`) — the trunk's `timeSeconds` is
 * elapsed since the environment started, so the rate matches and only a
 * constant rotation offset differs, which is unobservable.
 */
internal fun EnvironmentRenderer.bindStarBloom(s: EnvSample, timeSeconds: Float) {
    if (!skyLayerVisible || !cloudsAndStarsVisible) {
        if (starInScene && starEntity != 0) {
            scene.remove(starEntity)
            starInScene = false
        }
        return
    }
    val alpha = starAlpha(s.sky.starBrightness)
    val curFetched = gpuTextures.get(s.sky.bloomId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
    val nxt = if (s.skyNext.bloomId != s.sky.bloomId) {
        gpuTextures.get(s.skyNext.bloomId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
    } else {
        curFetched
    }
    val cur = if (s.skyNext.bloomId != s.sky.bloomId) {
        gpuTextures.peekResident(s.sky.bloomId, colorSpace = TextureColorSpace.SRGB)
    } else {
        nxt
    }
    val bind = resolveStarBind(s.sky.bloomId, s.skyNext.bloomId, cur != null, nxt != null, alpha)
    if (bind.bind) {
        if (!starInScene) {
            scene.addEntity(starEntity)
            starInScene = true
        }
        val curGpu = cur!!
        val nxtGpu = nxt ?: curGpu
        val curTex = curGpu.texture
        val nxtTex = nxtGpu.texture
        if (appliedBloom != bind.currentId || appliedBloomTex !== curTex) {
            starsMi.setParameter("uBloom", curTex, materials.sampler)
            appliedBloom = bind.currentId
            appliedBloomTex = curTex
        }
        if (appliedBloomNext != bind.nextId || appliedBloomNextTex !== nxtTex) {
            starsMi.setParameter("uBloomNext", nxtTex, materials.sampler)
            appliedBloomNext = bind.nextId
            appliedBloomNextTex = nxtTex
        }
        val bloomUseFlag = TextureRebindLogic.resolveLitColorUseFlag(
            hasTexture = true,
            requiresShaderSrgbDecode = curGpu.requiresShaderSrgbDecode || nxtGpu.requiresShaderSrgbDecode,
        )
        if (appliedBloomUseFlag != bloomUseFlag) {
            starsMi.setParameter("uUseTexture", bloomUseFlag)
            appliedBloomUseFlag = bloomUseFlag
        }
        starsMi.setParameter("uCustomAlpha", alpha.toFloat())
        starsMi.setParameter("uStarTime", timeSeconds)
        starsMi.setParameter("uStarAngle", timeSeconds * 0.01f)
    } else if (starInScene) {
        scene.remove(starEntity)
        starsMi.setParameter("uBloom", materials.white, materials.sampler)
        starsMi.setParameter("uBloomNext", materials.white, materials.sampler)
        if (appliedBloomUseFlag != 1f) {
            starsMi.setParameter("uUseTexture", 1f)
            appliedBloomUseFlag = 1f
        }
        starInScene = false
        appliedBloom = null
        appliedBloomTex = null
        appliedBloomNext = null
        appliedBloomNextTex = null
    }
}

/**
 * Fetch + bind the sun/moon disc textures for the sky shader (design §6, sun/moon discs —
 * fetch + bind, session 214). Runs at most once per second (syncEnvironment's throttle);
 * [GpuTextures.get] returns null while a map is still downloading or has failed, and retries
 * on the next sync, like the refreshTextures pattern — a failed map retries every sync, no
 * back-off built. The bind itself follows [resolveSunMoonBind]: the sun cross-fades by the
 * day-cycle bracket blend (the viewer's `blend_factor`), the moon binds the current texture
 * only (its blend lines are commented out), and a disc whose body is down or whose texture
 * has not landed stays off — the viewer draws nothing with a null texture, and the default
 * sky has no sun texture at all, so the sun flag stays 0 there. Applied ids are tracked so
 * a bind re-issues only when the bound id moves; a move to a not-yet-downloaded current map
 * turns that disc back off until it lands.
 */
internal fun EnvironmentRenderer.bindSunMoonTextures(s: EnvSample) {
    val sunCurFetched = s.sky.sunId?.let { gpuTextures.get(it, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false) }
    val _ = if (s.skyNext.sunId != null && s.skyNext.sunId != s.sky.sunId) {
        gpuTextures.get(s.skyNext.sunId!!, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
    } else {
        sunCurFetched
    }
    val moonCurTex = gpuTextures.get(s.sky.moonId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
    val sunCurTex = s.sky.sunId?.let { gpuTextures.peekResident(it, colorSpace = TextureColorSpace.SRGB) }
    val sunNxtTex = s.skyNext.sunId?.let { gpuTextures.peekResident(it, colorSpace = TextureColorSpace.SRGB) }
    val bind = resolveSunMoonBind(
        s.sky.sunId, s.skyNext.sunId, sunCurTex != null, sunNxtTex != null, s.state.sunUp, s.skyBlend,
        s.sky.moonId, moonCurTex != null, s.state.moonUp,
    )

    // The resolver's ids name the textures to bind: in the tex_b-only branch the "current"
    // id IS the next sky's id, so the texture is looked up by id, not by slot.
    fun sunTexFor(id: UUID?) = when (id) {
        s.sky.sunId -> sunCurTex
        s.skyNext.sunId -> sunNxtTex
        else -> null
    }
    if (bind.bindSun) {
        val sunCurGpu = sunTexFor(bind.sunCurrentId)!!
        val sunNxtGpu = sunTexFor(bind.sunNextId)!!
        val sunTex = sunCurGpu.texture
        val sunNxt = sunNxtGpu.texture
        if (appliedSun != bind.sunCurrentId || appliedSunTex !== sunTex) {
            skyMi.setParameter("uSunTexture", sunTex, materials.sampler)
            appliedSun = bind.sunCurrentId
            appliedSunTex = sunTex
        }
        if (appliedSunNext != bind.sunNextId || appliedSunNextTex !== sunNxt) {
            skyMi.setParameter("uSunTextureNext", sunNxt, materials.sampler)
            appliedSunNext = bind.sunNextId
            appliedSunNextTex = sunNxt
        }
        if (appliedSunBlend != bind.sunBlend) {
            skyMi.setParameter("uSunBlend", bind.sunBlend.toFloat())
            appliedSunBlend = bind.sunBlend
        }
        val sunUseFlag = TextureRebindLogic.resolveLitColorUseFlag(
            hasTexture = true,
            requiresShaderSrgbDecode = sunCurGpu.requiresShaderSrgbDecode || sunNxtGpu.requiresShaderSrgbDecode,
        )
        if (appliedSunUseFlag != sunUseFlag) {
            skyMi.setParameter("uUseSunTexture", sunUseFlag)
            appliedSunUseFlag = sunUseFlag
        }
    } else if (appliedSunUseFlag != 0f) {
        skyMi.setParameter("uSunTexture", materials.white, materials.sampler)
        skyMi.setParameter("uSunTextureNext", materials.white, materials.sampler)
        skyMi.setParameter("uUseSunTexture", 0f)
        appliedSunUseFlag = 0f
        appliedSun = null
        appliedSunTex = null
        appliedSunNext = null
        appliedSunNextTex = null
        appliedSunBlend = -1.0
    }
    if (bind.bindMoon) {
        val moonGpu = moonCurTex!!
        val moonTex = moonGpu.texture
        if (appliedMoon != bind.moonCurrentId || appliedMoonTex !== moonTex) {
            skyMi.setParameter("uMoonTexture", moonTex, materials.sampler)
            appliedMoon = bind.moonCurrentId
            appliedMoonTex = moonTex
        }
        val moonUseFlag = TextureRebindLogic.resolveLitColorUseFlag(
            hasTexture = true,
            requiresShaderSrgbDecode = moonGpu.requiresShaderSrgbDecode,
        )
        if (appliedMoonUseFlag != moonUseFlag) {
            skyMi.setParameter("uUseMoonTexture", moonUseFlag)
            appliedMoonUseFlag = moonUseFlag
        }
    } else if (appliedMoonUseFlag != 0f) {
        skyMi.setParameter("uMoonTexture", materials.white, materials.sampler)
        skyMi.setParameter("uUseMoonTexture", 0f)
        appliedMoonUseFlag = 0f
        appliedMoon = null
        appliedMoonTex = null
    }
}

/**
 * Fetch + bind the rainbow/halo textures for the sky shader (design §6, halo/rainbow —
 * fetch + bind, session 221). Runs at most once per second (syncEnvironment's throttle);
 * [GpuTextures.get] returns null while a map is still downloading or has failed, and retries
 * on the next sync, like the refreshTextures pattern — a failed map retries every sync, no
 * back-off built. The bind itself follows [resolveHaloRainbowBind]: neither texture
 * cross-fades (the viewer binds the current texture only, like the moon), and the
 * no-light hobble zeroes both levels when neither body is up while droplet_radius passes
 * through unchanged. The levels ride here every sync (they are per-sync uniforms, not
 * bind state). Applied ids are tracked so a bind re-issues only when the bound id moves;
 * a move to a not-yet-downloaded current map turns that term back off until it lands — a
 * deliberate trunk improvement over the viewer's init-only fetch (design §6, W-8).
 */
internal fun EnvironmentRenderer.bindRainbowHaloTextures(s: EnvSample) {
    val _ = gpuTextures.get(s.sky.rainbowId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
    val haloTex = gpuTextures.get(s.sky.haloId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
    val rainbowTex = gpuTextures.peekResident(s.sky.rainbowId, colorSpace = TextureColorSpace.SRGB)
    val bind = resolveHaloRainbowBind(
        s.sky.rainbowId, rainbowTex != null, s.sky.moistureLevel, s.sky.dropletRadius,
        s.sky.haloId, haloTex != null, s.sky.iceLevel,
        s.state.sunUp, s.state.moonUp,
    )
    skyMi.setParameter("uMoistureLevel", bind.moistureLevel.toFloat())
    skyMi.setParameter("uDropletRadius", bind.dropletRadius.toFloat())
    skyMi.setParameter("uIceLevel", bind.iceLevel.toFloat())
    if (bind.bindRainbow) {
        val rGpu = rainbowTex!!
        val rTex = rGpu.texture
        if (appliedRainbow != bind.rainbowId || appliedRainbowTex !== rTex) {
            skyMi.setParameter("uRainbowTexture", rTex, materials.sampler)
            appliedRainbow = bind.rainbowId
            appliedRainbowTex = rTex
        }
        val rainbowUseFlag = TextureRebindLogic.resolveLitColorUseFlag(
            hasTexture = true,
            requiresShaderSrgbDecode = rGpu.requiresShaderSrgbDecode,
        )
        if (appliedRainbowUseFlag != rainbowUseFlag) {
            skyMi.setParameter("uUseRainbowTexture", rainbowUseFlag)
            appliedRainbowUseFlag = rainbowUseFlag
        }
    } else if (appliedRainbowUseFlag != 0f) {
        skyMi.setParameter("uRainbowTexture", materials.white, materials.sampler)
        skyMi.setParameter("uUseRainbowTexture", 0f)
        appliedRainbowUseFlag = 0f
        appliedRainbow = null
        appliedRainbowTex = null
    }
    if (bind.bindHalo) {
        val hGpu = haloTex!!
        val hTex = hGpu.texture
        if (appliedHalo != bind.haloId || appliedHaloTex !== hTex) {
            skyMi.setParameter("uHaloTexture", hTex, materials.sampler)
            appliedHalo = bind.haloId
            appliedHaloTex = hTex
        }
        val haloUseFlag = TextureRebindLogic.resolveLitColorUseFlag(
            hasTexture = true,
            requiresShaderSrgbDecode = hGpu.requiresShaderSrgbDecode,
        )
        if (appliedHaloUseFlag != haloUseFlag) {
            skyMi.setParameter("uUseHaloTexture", haloUseFlag)
            appliedHaloUseFlag = haloUseFlag
        }
    } else if (appliedHaloUseFlag != 0f) {
        skyMi.setParameter("uHaloTexture", materials.white, materials.sampler)
        skyMi.setParameter("uUseHaloTexture", 0f)
        appliedHaloUseFlag = 0f
        appliedHalo = null
        appliedHaloTex = null
    }
}

/** Record all texture UUIDs currently bound to sky, cloud, star, and region water samplers. */
internal fun EnvironmentRenderer.collectActiveTexturesImpl(out: MutableSet<UUID>) {
    waterDriver.collectActiveTextures(out)
    appliedCloudNoise?.let { out += it }
    appliedCloudNoiseNext?.let { out += it }
    appliedBloom?.let { out += it }
    appliedBloomNext?.let { out += it }
    appliedSun?.let { out += it }
    appliedSunNext?.let { out += it }
    appliedMoon?.let { out += it }
    appliedRainbow?.let { out += it }
    appliedHalo?.let { out += it }
}

/** Rebind or safely unbind any environment sampler referencing [oldTexture] before Filament destroys it. */
internal fun EnvironmentRenderer.onBeforeDestroyTextureImpl(
    oldTexture: Texture,
    replacement: Texture?,
    replacementRequiresShaderSrgbDecode: Boolean = false,
) {
    val target = replacement ?: materials.white
    val replacementUseFlag = TextureRebindLogic.resolveLitColorUseFlag(
        hasTexture = replacement != null,
        requiresShaderSrgbDecode = replacementRequiresShaderSrgbDecode,
    )
    waterDriver.onBeforeDestroyTexture(oldTexture, replacement)
    if (appliedCloudNoiseTex === oldTexture || appliedCloudNoiseNextTex === oldTexture) {
        if (appliedCloudNoiseTex === oldTexture) {
            cloudMi.setParameter("uCloudNoise", target, materials.sampler)
            appliedCloudNoiseTex = replacement
            if (replacement == null) appliedCloudNoise = null
        }
        if (appliedCloudNoiseNextTex === oldTexture) {
            cloudMi.setParameter("uCloudNoiseNext", target, materials.sampler)
            appliedCloudNoiseNextTex = replacement
            if (replacement == null) appliedCloudNoiseNext = null
        }
        if (replacement == null && cloudInScene) {
            scene.remove(cloudEntity)
            cloudInScene = false
            appliedCloudBlend = -1.0
        }
    }
    if (appliedBloomTex === oldTexture || appliedBloomNextTex === oldTexture) {
        if (appliedBloomTex === oldTexture) {
            starsMi.setParameter("uBloom", target, materials.sampler)
            appliedBloomTex = replacement
            if (replacement == null) appliedBloom = null
        }
        if (appliedBloomNextTex === oldTexture) {
            starsMi.setParameter("uBloomNext", target, materials.sampler)
            appliedBloomNextTex = replacement
            if (replacement == null) appliedBloomNext = null
        }
        if (replacement != null) {
            if (appliedBloomUseFlag != replacementUseFlag) {
                starsMi.setParameter("uUseTexture", replacementUseFlag)
                appliedBloomUseFlag = replacementUseFlag
            }
        } else if (starInScene) {
            scene.remove(starEntity)
            starInScene = false
            if (appliedBloomUseFlag != 1f) {
                starsMi.setParameter("uUseTexture", 1f)
                appliedBloomUseFlag = 1f
            }
        }
    }
    if (appliedSunTex === oldTexture || appliedSunNextTex === oldTexture) {
        if (appliedSunTex === oldTexture) {
            skyMi.setParameter("uSunTexture", target, materials.sampler)
            appliedSunTex = replacement
            if (replacement == null) appliedSun = null
        }
        if (appliedSunNextTex === oldTexture) {
            skyMi.setParameter("uSunTextureNext", target, materials.sampler)
            appliedSunNextTex = replacement
            if (replacement == null) appliedSunNext = null
        }
        if (replacement != null) {
            if (appliedSunUseFlag != 0f && appliedSunUseFlag != replacementUseFlag) {
                skyMi.setParameter("uUseSunTexture", replacementUseFlag)
                appliedSunUseFlag = replacementUseFlag
            }
        } else if (appliedSunUseFlag != 0f) {
            skyMi.setParameter("uUseSunTexture", 0f)
            appliedSunUseFlag = 0f
            appliedSunBlend = -1.0
        }
    }
    if (appliedMoonTex === oldTexture) {
        skyMi.setParameter("uMoonTexture", target, materials.sampler)
        appliedMoonTex = replacement
        if (replacement != null) {
            if (appliedMoonUseFlag != 0f && appliedMoonUseFlag != replacementUseFlag) {
                skyMi.setParameter("uUseMoonTexture", replacementUseFlag)
                appliedMoonUseFlag = replacementUseFlag
            }
        } else {
            appliedMoon = null
            if (appliedMoonUseFlag != 0f) {
                skyMi.setParameter("uUseMoonTexture", 0f)
                appliedMoonUseFlag = 0f
            }
        }
    }
    if (appliedRainbowTex === oldTexture) {
        skyMi.setParameter("uRainbowTexture", target, materials.sampler)
        appliedRainbowTex = replacement
        if (replacement != null) {
            if (appliedRainbowUseFlag != 0f && appliedRainbowUseFlag != replacementUseFlag) {
                skyMi.setParameter("uUseRainbowTexture", replacementUseFlag)
                appliedRainbowUseFlag = replacementUseFlag
            }
        } else {
            appliedRainbow = null
            if (appliedRainbowUseFlag != 0f) {
                skyMi.setParameter("uUseRainbowTexture", 0f)
                appliedRainbowUseFlag = 0f
            }
        }
    }
    if (appliedHaloTex === oldTexture) {
        skyMi.setParameter("uHaloTexture", target, materials.sampler)
        appliedHaloTex = replacement
        if (replacement != null) {
            if (appliedHaloUseFlag != 0f && appliedHaloUseFlag != replacementUseFlag) {
                skyMi.setParameter("uUseHaloTexture", replacementUseFlag)
                appliedHaloUseFlag = replacementUseFlag
            }
        } else {
            appliedHalo = null
            if (appliedHaloUseFlag != 0f) {
                skyMi.setParameter("uUseHaloTexture", 0f)
                appliedHaloUseFlag = 0f
            }
        }
    }
}
