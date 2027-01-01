package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.CategoryBeacon
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.ParticleSprite
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Per-[DeviceTier] capacity limits for GLES particle, sky-beacon, and precipitation effect buffers.
 */
internal data class GlesEffectBufferCapacities(
    val maxParticles: Int,
    val maxBeacons: Int,
    val maxWeatherDrops: Int,
) {
    val maxParticleAndBeaconQuads: Int
        get() = maxParticles + maxBeacons

    val particleDirectBytes: Int
        get() = maxParticleAndBeaconQuads * GlesParticleBatchPacker.BYTES_PER_QUAD

    val particleVboBytes: Int
        get() = particleDirectBytes

    val particleIboBytes: Int
        get() = maxParticleAndBeaconQuads * GlesParticleBatchPacker.INDICES_PER_QUAD * GlesParticleBatchPacker.INDEX_BYTES

    val weatherVboBytes: Int
        get() = maxWeatherDrops * 4 * WEATHER_VERTEX_STRIDE_BYTES

    val weatherIboBytes: Int
        get() = maxWeatherDrops * 6 * GlesParticleBatchPacker.INDEX_BYTES

    val totalPeakBytes: Int
        get() = particleDirectBytes + particleVboBytes + particleIboBytes + weatherVboBytes + weatherIboBytes

    companion object {
        const val WEATHER_VERTEX_STRIDE_BYTES: Int = 12 + 8 + 8
    }
}

/**
 * Resolves GLES particle, beacon (`1 + maxCategoryBeacons`), and weather drop capacities from the
 * active [DeviceTier] without mutating user preferences.
 */
internal fun resolveGlesEffectBufferCapacities(deviceTier: DeviceTier): GlesEffectBufferCapacities {
    val tierDefaults = DeviceTierDefaults.forTier(deviceTier)
    val renderPolicy = RenderTierPolicy.forTier(deviceTier)
    val maxParticles = tierDefaults.maxParticles.coerceAtLeast(0)
    val maxBeacons = (renderPolicy.maxCategoryBeacons + 1).coerceAtLeast(1)
    val maxWeatherDrops = tierDefaults.maxWeatherDrops.coerceAtLeast(0)
    require((maxParticles + maxBeacons) * GlesParticleBatchPacker.VERTICES_PER_QUAD <= GlesParticleBatchPacker.MAX_UNSIGNED_SHORT_VERTICES) {
        "GLES particle + beacon vertex count ${(maxParticles + maxBeacons) * GlesParticleBatchPacker.VERTICES_PER_QUAD} exceeds 16-bit GL_UNSIGNED_SHORT limit"
    }
    require(maxWeatherDrops * GlesParticleBatchPacker.VERTICES_PER_QUAD <= GlesParticleBatchPacker.MAX_UNSIGNED_SHORT_VERTICES) {
        "GLES weather vertex count ${maxWeatherDrops * GlesParticleBatchPacker.VERTICES_PER_QUAD} exceeds 16-bit GL_UNSIGNED_SHORT limit"
    }
    return GlesEffectBufferCapacities(
        maxParticles = maxParticles,
        maxBeacons = maxBeacons,
        maxWeatherDrops = maxWeatherDrops,
    )
}

internal const val CATEGORY_BEACON_HEIGHT_METERS: Float = 96f

internal fun GlesEnvironmentPasses.isParticleTextureReady(texId: UUID): Boolean {
    if (AvatarTextureSlots.isInvisibleTexture(texId)) return false
    val hasRequestedTexture = texId != FaceAppearance.NULL_ID && texId != FaceAppearance.BLANK_ID
    return FilamentRenderPolicy.shouldRenderParticleBatch(
        hasRequestedTexture = hasRequestedTexture,
        textureResident = hasRequestedTexture && textures.peekResident(texId) != null,
    )
}

internal fun GlesEnvironmentPasses.createParticleDrawSink(): GlesParticleDrawSink = object : GlesParticleDrawSink {
    override fun orphanVbo(capacityBytes: Int) {
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, capacityBytes, null, GLES20.GL_STREAM_DRAW)
    }

    override fun uploadVbo(
        offsetBytes: Int,
        sizeBytes: Int,
        data: ByteBuffer,
    ) {
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, offsetBytes, sizeBytes, data)
    }

    override fun drawParticleBatch(
        textureId: UUID,
        blendMode: Int,
        indexCount: Int,
        indexByteOffset: Int,
    ) {
        if (AvatarTextureSlots.isInvisibleTexture(textureId)) return
        val useWhite = textureId == FaceAppearance.NULL_ID || textureId == FaceAppearance.BLANK_ID
        val particleTex = if (useWhite) null else textures.peekResident(textureId)
        if (!FilamentRenderPolicy.shouldRenderParticleBatch(
                hasRequestedTexture = !useWhite,
                textureResident = particleTex != null,
            )
        ) {
            return
        }
        val glTex = particleTex?.glId ?: textures.whiteTextureId
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTex)
        GLES20.glUniform1f(activeParticleTexFlipYLoc, if (particleTex?.isTopDown == true) 1f else 0f)
        if (activeParticleUseSceneDepthLoc >= 0) {
            GLES20.glUniform1f(
                activeParticleUseSceneDepthLoc,
                GlesEnvironmentPasses.resolveParticleSoftFadeMode(activeParticleUseSceneDepth, blendMode),
            )
        }
        if (activeParticleFogModeLoc >= 0) {
            GLES20.glUniform1f(activeParticleFogModeLoc, GlesEnvironmentPasses.resolveParticleFogMode(blendMode))
        }
        GLES20.glBlendFunc(
            GlesEnvironmentPasses.resolveParticleBlendSrcFactor(blendMode),
            GlesEnvironmentPasses.resolveParticleBlendDstFactor(blendMode),
        )
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indexByteOffset)
        activeParticleCounters?.recordIndexedTriangles(indexCount)
    }

    override fun drawBeacons(
        indexCount: Int,
        indexByteOffset: Int,
    ) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures.whiteTextureId)
        GLES20.glUniform1f(activeParticleTexFlipYLoc, 0f)
        if (activeParticleUseSceneDepthLoc >= 0) {
            GLES20.glUniform1f(activeParticleUseSceneDepthLoc, GlesEnvironmentPasses.PARTICLE_SOFT_FADE_DISABLED)
        }
        if (activeParticleFogModeLoc >= 0) {
            GLES20.glUniform1f(activeParticleFogModeLoc, GlesEnvironmentPasses.PARTICLE_FOG_MODE_DISABLED)
        }
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indexByteOffset)
        activeParticleCounters?.recordIndexedTriangles(indexCount)
    }

    override fun drawObjectUpdateBlips(
        indexCount: Int,
        indexByteOffset: Int,
    ) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures.whiteTextureId)
        GLES20.glUniform1f(activeParticleTexFlipYLoc, 0f)
        if (activeParticleUseSceneDepthLoc >= 0) {
            GLES20.glUniform1f(activeParticleUseSceneDepthLoc, GlesEnvironmentPasses.PARTICLE_SOFT_FADE_DISABLED)
        }
        if (activeParticleFogModeLoc >= 0) {
            GLES20.glUniform1f(activeParticleFogModeLoc, GlesEnvironmentPasses.PARTICLE_FOG_MODE_DISABLED)
        }
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthFunc(GLES20.GL_ALWAYS)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indexByteOffset)
        GLES20.glDepthFunc(GLES20.GL_LESS)
        activeParticleCounters?.recordIndexedTriangles(indexCount)
    }
}

internal fun GlesEnvironmentPasses.drawParticlesAndBeaconImpl(
    program: GlesProgram?,
    viewProj: FloatArray,
    sprites: List<ParticleSprite>,
    beacon: WorldBeacon?,
    rx: Float,
    ry: Float,
    rz: Float,
    ux: Float,
    uy: Float,
    uz: Float,
    maxSpritesTotal: Int = maxParticles,
    linearOutput: Boolean = false,
    categoryBeacons: List<CategoryBeacon> = emptyList(),
    beaconHalfWidth: Float = 0.22f,
    cameraPos: FloatArray? = null,
    lighting: Lighting? = null,
    bloomStrength: Float = 0f,
) {
    val singleBatch = if (sprites.isEmpty()) {
        ParticleBatchSet.EMPTY
    } else {
        val scratch = legacySingleParticleBatch ?: ParticleBatchSet(1).also { legacySingleParticleBatch = it }
        scratch.clear()
        val buf = scratch.getOrCreate(
            FaceAppearance.BLANK_ID,
            blendMode = ParticleParams.DEFAULT_BLEND_MODE,
            expectedAdditionalSprites = sprites.size,
        )
        for (i in sprites.indices) {
            buf.add(sprites[i])
        }
        scratch
    }
    drawParticlesAndBeacon(
        program = program,
        viewProj = viewProj,
        particleBatches = singleBatch,
        beacon = beacon,
        rx = rx,
        ry = ry,
        rz = rz,
        ux = ux,
        uy = uy,
        uz = uz,
        maxSpritesTotal = maxSpritesTotal,
        linearOutput = linearOutput,
        categoryBeacons = categoryBeacons,
        beaconHalfWidth = beaconHalfWidth,
        cameraPos = cameraPos,
        lighting = lighting,
        bloomStrength = bloomStrength,
    )
}

internal fun GlesEnvironmentPasses.drawParticlesAndBeaconImpl(
    program: GlesProgram?,
    viewProj: FloatArray,
    particleBatches: ParticleBatchSet,
    beacon: WorldBeacon?,
    rx: Float,
    ry: Float,
    rz: Float,
    ux: Float,
    uy: Float,
    uz: Float,
    maxSpritesTotal: Int = maxParticles,
    linearOutput: Boolean = false,
    categoryBeacons: List<CategoryBeacon> = emptyList(),
    beaconHalfWidth: Float = 0.22f,
    frustumCuller: FrustumCuller? = null,
    cameraPos: FloatArray? = null,
    lighting: Lighting? = null,
    bloomStrength: Float = 0f,
    counters: GlesFrameCounters? = null,
    aurora: AuroraAtmosphereFrame? = null,
    viewportWidth: Int = 1,
    viewportHeight: Int = 1,
    cameraNear: Float = 0.25f,
    cameraFar: Float = 512f,
    sceneDepthTexId: Int = 0,
    softFadeDistance: Float = app.linkpoint.viewer.world.ParticleBatch.DEFAULT_SOFT_FADE_DISTANCE_METERS,
    objectUpdateBlips: List<app.linkpoint.core.scene.ObjectUpdateBlip> = emptyList(),
    nowNanos: Long = 0L,
) {
    if (program == null) return
    val hasParticles = particleBatches.hasAnySprites() && maxSpritesTotal > 0
    if (!hasParticles && beacon == null && categoryBeacons.isEmpty() && objectUpdateBlips.isEmpty()) return

    // Pre-upload particle textures outside the VBO/attribute draw state before glDrawElements.
    if (hasParticles) {
        var needsDrain = false
        for (b in 0 until particleBatches.batchCount) {
            if (particleBatches.bufferAt(b).isEmpty) continue
            val texId = particleBatches.textureIdAt(b)
            if (texId == FaceAppearance.NULL_ID ||
                texId == FaceAppearance.BLANK_ID ||
                AvatarTextureSlots.isInvisibleTexture(texId)
            ) {
                continue
            }
            if (textures.peekResident(texId) == null) {
                textures.enqueuePriority(
                    texId,
                    PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    16f,
                    targetMaxDimension = 256,
                    highPriority = false,
                )
                needsDrain = true
            }
        }
        if (needsDrain && textures.canAcceptForegroundUpload()) {
            textures.drainPriorityQueueAndCollectUploaded(maxItems = 4)
        }
        for (b in 0 until particleBatches.batchCount) {
            if (particleBatches.bufferAt(b).isEmpty) continue
            val texId = particleBatches.textureIdAt(b)
            if (texId == FaceAppearance.NULL_ID ||
                texId == FaceAppearance.BLANK_ID ||
                AvatarTextureSlots.isInvisibleTexture(texId)
            ) {
                continue
            }
            if (textures.peekResident(texId) == null) {
                textures.get(texId, targetMaxDimension = 256)
            }
        }
    }

    if (!ensureParticleBuffers()) return
    val packer = particlePacker ?: return
    val data = particleData ?: return

    val camX = if (cameraPos != null && cameraPos.size >= 3) cameraPos[0] else 0f
    val camY = if (cameraPos != null && cameraPos.size >= 3) cameraPos[1] else 0f
    val camZ = if (cameraPos != null && cameraPos.size >= 3) cameraPos[2] else 0f
    val totalQuads =
        packer.packFrame(
            outBuffer = data,
            particleBatches = particleBatches,
            beacon = beacon,
            categoryBeacons = categoryBeacons,
            rx = rx,
            ry = ry,
            rz = rz,
            ux = ux,
            uy = uy,
            uz = uz,
            maxSpritesTotal = maxSpritesTotal,
            beaconHalfWidth = beaconHalfWidth,
            frustumCuller = frustumCuller,
            camX = camX,
            camY = camY,
            camZ = camZ,
            shouldRenderTexture = shouldRenderParticleTexture,
            objectUpdateBlips = objectUpdateBlips,
            nowNanos = nowNanos,
        )
    if (totalQuads <= 0) return

    GLES20.glEnable(GLES20.GL_BLEND)
    GLES20.glDepthMask(false)
    GLES20.glDisable(GLES20.GL_CULL_FACE)

    program.use()
    if (!program.usesFrameUbo) {
        val viewProjLoc = program.uniform("uViewProj")
        if (viewProjLoc >= 0) {
            GLES20.glUniformMatrix4fv(viewProjLoc, 1, false, viewProj, 0)
        }
        val lightDirLoc = program.uniform("uLightDir")
        if (lightDirLoc >= 0) {
            GLES20.glUniform3fv(lightDirLoc, 1, lighting?.lightDir ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_LIGHT_DIR, 0)
        }
        val lightColorLoc = program.uniform("uLightColor")
        if (lightColorLoc >= 0) {
            GLES20.glUniform3fv(lightColorLoc, 1, lighting?.lightColor ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_LIGHT_COLOR, 0)
        }
        val ambientLoc = program.uniform("uAmbientColor")
        if (ambientLoc >= 0) {
            GLES20.glUniform3fv(ambientLoc, 1, lighting?.ambient ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_AMBIENT_COLOR, 0)
        }
        val bloomLoc = program.uniform("uBloomStrength")
        if (bloomLoc >= 0) {
            GLES20.glUniform1f(bloomLoc, bloomStrength)
        }
        val fogColorLoc = program.uniform("uFogColor")
        if (fogColorLoc >= 0) {
            val fogColor = aurora?.skyFogHorizonColor ?: lighting?.fogColor ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_FOG_COLOR
            GLES20.glUniform3fv(fogColorLoc, 1, fogColor, 0)
        }
        val fogDensityLoc = program.uniform("uFogDensity")
        if (fogDensityLoc >= 0) {
            GLES20.glUniform1f(fogDensityLoc, aurora?.skyFogDensity ?: 0f)
        }
        val fogHeightFalloffLoc = program.uniform("uFogHeightFalloff")
        if (fogHeightFalloffLoc >= 0) {
            GLES20.glUniform1f(fogHeightFalloffLoc, aurora?.skyFogHeightFalloff ?: 0f)
        }
        val fogInscatterLoc = program.uniform("uFogInscatterColor")
        if (fogInscatterLoc >= 0) {
            val fogInscatter =
                aurora?.fogInscatterColor
                    ?: aurora?.skyFogHorizonColor
                    ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_FOG_COLOR
            GLES20.glUniform3fv(fogInscatterLoc, 1, fogInscatter, 0)
        }
        val waterHeightLoc = program.uniform("uWaterHeight")
        if (waterHeightLoc >= 0) {
            GLES20.glUniform1f(waterHeightLoc, lighting?.waterHeight ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_WATER_HEIGHT)
        }
        val waterFogColorLoc = program.uniform("uWaterFogColor")
        if (waterFogColorLoc >= 0) {
            GLES20.glUniform3fv(waterFogColorLoc, 1, lighting?.fogColor ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_FOG_COLOR, 0)
        }
        val waterFogDensityLoc = program.uniform("uWaterFogDensity")
        if (waterFogDensityLoc >= 0) {
            GLES20.glUniform1f(waterFogDensityLoc, lighting?.fogDensity ?: 0f)
        }
        val waterFogKsLoc = program.uniform("uWaterFogKS")
        if (waterFogKsLoc >= 0) {
            GLES20.glUniform1f(waterFogKsLoc, lighting?.fogKS ?: 0f)
        }
        val cameraPosLoc = program.uniform("uCameraPos")
        if (cameraPosLoc >= 0) {
            GLES20.glUniform3fv(cameraPosLoc, 1, cameraPos ?: GlesEnvironmentPasses.DEFAULT_PARTICLE_CAMERA_POS, 0)
        }
    }
    val useSceneDepth = isEs3 && sceneDepthTexId != 0
    if (isEs3) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(
            GLES20.GL_TEXTURE_2D,
            if (useSceneDepth) sceneDepthTexId else textures.whiteTextureId,
        )
        val sceneDepthLoc = program.uniform("uSceneDepthMap")
        if (sceneDepthLoc >= 0) {
            GLES20.glUniform1i(sceneDepthLoc, 1)
        }
        val vpNearFarLoc = program.uniform("uViewportNearFar")
        if (vpNearFarLoc >= 0) {
            val safeNear = cameraNear.coerceAtLeast(0.01f)
            val safeFar = cameraFar.coerceAtLeast(safeNear + 1f)
            GLES20.glUniform4f(
                vpNearFarLoc,
                1f / viewportWidth.coerceAtLeast(1).toFloat(),
                1f / viewportHeight.coerceAtLeast(1).toFloat(),
                safeNear,
                safeFar,
            )
        }
        val softFadeLoc = program.uniform("uSoftFadeDistance")
        if (softFadeLoc >= 0) {
            GLES20.glUniform1f(softFadeLoc, softFadeDistance.coerceAtLeast(0.05f))
        }
    }
    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    GLES20.glUniform1i(program.uniform("uTex"), 0)
    val linearOutLoc = program.uniform("uLinearOutput")
    if (linearOutLoc >= 0) {
        GLES20.glUniform1f(linearOutLoc, if (linearOutput) 1f else 0f)
    }
    activeParticleTexFlipYLoc = program.uniform("uTexFlipY")
    activeParticleUseSceneDepthLoc = program.uniform("uUseSceneDepth")
    activeParticleFogModeLoc = program.uniform("uParticleFogMode")
    activeParticleUseSceneDepth = useSceneDepth

    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, particleVbo)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, particleIbo)

    val locPos = program.attrib("aPosition")
    val locCol = program.attrib("aColor")
    val locUv = program.attrib("aUv")
    val locParams = program.attrib("aParticleParams")
    if (locPos >= 0) {
        GLES20.glEnableVertexAttribArray(locPos)
        GLES20.glVertexAttribPointer(locPos, 3, GLES20.GL_FLOAT, false, particleStride, 0)
    }
    if (locCol >= 0) {
        GLES20.glEnableVertexAttribArray(locCol)
        GLES20.glVertexAttribPointer(locCol, 4, GLES20.GL_FLOAT, false, particleStride, 12)
    }
    if (locUv >= 0) {
        GLES20.glEnableVertexAttribArray(locUv)
        GLES20.glVertexAttribPointer(locUv, 2, GLES20.GL_FLOAT, false, particleStride, 28)
    }
    if (locParams >= 0) {
        GLES20.glEnableVertexAttribArray(locParams)
        GLES20.glVertexAttribPointer(locParams, 2, GLES20.GL_FLOAT, false, particleStride, 36)
    }

    activeParticleCounters = counters
    try {
        packer.dispatch(data, particleDrawSink)
    } finally {
        activeParticleCounters = null
        activeParticleUseSceneDepth = false
        activeParticleUseSceneDepthLoc = -1
        activeParticleFogModeLoc = -1
        if (isEs3) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
    if (locParams >= 0) GLES20.glDisableVertexAttribArray(locParams)
    if (locUv >= 0) GLES20.glDisableVertexAttribArray(locUv)
    if (locCol >= 0) GLES20.glDisableVertexAttribArray(locCol)
    if (locPos >= 0) GLES20.glDisableVertexAttribArray(locPos)
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    GLES20.glDepthMask(true)
    GLES20.glDisable(GLES20.GL_BLEND)
}

internal fun GlesEnvironmentPasses.ensureParticleBuffers(): Boolean {
    if (particleVbo != 0 && particleIbo != 0 && particlePacker != null && particleData != null) {
        return true
    }
    if (maxParticles + maxBeacons <= 0) return false
    val packer = particlePacker ?: GlesParticleBatchPacker(
        maxParticles = maxParticles,
        maxBeacons = maxBeacons,
    ).also { particlePacker = it }
    if (particleData == null) {
        particleData =
            ByteBuffer
                .allocateDirect(packer.vertexBufferCapacityBytes)
                .order(ByteOrder.nativeOrder())
    }
    if (particleVbo == 0 || particleIbo == 0) {
        buildParticleBuffers(packer)
    }
    return particleVbo != 0 && particleIbo != 0
}

internal fun GlesEnvironmentPasses.buildParticleBuffers(packer: GlesParticleBatchPacker) {
    val existing = intArrayOf(particleVbo, particleIbo).filter { it != 0 }.toIntArray()
    if (existing.isNotEmpty()) {
        GLES20.glDeleteBuffers(existing.size, existing, 0)
        particleVbo = 0
        particleIbo = 0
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
    val idx =
        ByteBuffer
            .allocateDirect(packer.indexBufferCapacityBytes)
            .order(ByteOrder.nativeOrder())
    packer.fillQuadIndices(idx)
    particleVbo = ids[0]
    particleIbo = ids[1]
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, particleVbo)
    GLES20.glBufferData(
        GLES20.GL_ARRAY_BUFFER,
        packer.vertexBufferCapacityBytes,
        null,
        GLES20.GL_STREAM_DRAW,
    )
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, particleIbo)
    GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, idx.remaining(), idx, GLES20.GL_STATIC_DRAW)
    particleVboBytes = packer.vertexBufferCapacityBytes.toLong()
    particleIboBytes = idx.remaining().toLong()
    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
}
