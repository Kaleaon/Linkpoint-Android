package app.linkpoint.viewer.world.gles

/**
 * Required shader uniform expectations for environment-domain GLES programs
 * (`SKY`, `TERRAIN`, `WATER`, and `WEATHER_PRECIP`).
 */
object GlesEnvironmentShaderTestFixtures : GlesShaderUniformFixtureGroup {
    override val programIds: Set<GlesShaderProgramId> = setOf(
        GlesShaderProgramId.SKY,
        GlesShaderProgramId.TERRAIN,
        GlesShaderProgramId.WATER,
        GlesShaderProgramId.WEATHER_PRECIP,
    )

    override fun requiredUniforms(id: GlesShaderProgramId): List<String>? = when (id) {
        GlesShaderProgramId.SKY -> listOf(
            "uViewProj",
            "uHorizonColor",
            "uZenithColor",
            "uSunDir",
            "uSunColor",
            "uMoonDir",
            "uCloudTint",
            "uStarIntensity",
            "uTime",
            "uAuroraStrength",
            "uAuroraPhase",
            "uAuroraPrimary",
            "uAuroraSecondary",
        )

        GlesShaderProgramId.TERRAIN -> listOf(
            "uViewProj",
            "uComposition",
            "uDetailUse",
            "uBaseColorFactor0",
            "uBaseColorFactor1",
            "uBaseColorFactor2",
            "uBaseColorFactor3",
            "uEmissiveFactor0",
            "uEmissiveFactor1",
            "uEmissiveFactor2",
            "uEmissiveFactor3",
            "uTileScale",
            "uLightDir",
            "uLightColor",
            "uAmbientColor",
            "uLightCount",
            "uFogColor",
            "uFogDensity",
            "uFogHeightFalloff",
            "uFogInscatterColor",
            "uWaterHeight",
            "uWaterFogColor",
            "uWaterFogDensity",
            "uWaterFogKS",
            "uCameraPos",
        )

        GlesShaderProgramId.WATER -> listOf(
            "uViewProj",
            "uModel",
            "uNormalMap",
            "uUseNormalMap",
            "uNormalMapFlipY",
            "uTerrainHeightMap",
            "uUseTerrainHeight",
            "uTerrainHeightRange",
            "uRippleMap",
            "uRippleBounds",
            "uUseRippleMap",
            "uTime",
            "uCameraPos",
            "uWaterHeight",
            "uFogColor",
            "uFogDensity",
            "uSkyColor",
            "uZenithColor",
            "uSunColor",
            "uLightDir",
            "uLightColor",
            "uFresnelParams",
            "uWaveDirs",
            "uWaterWaveParams",
            "uWaveFrequency",
            "uWavePhase",
            "uWaveAmplitude",
            "uWaveDirection01",
            "uWaveDirection23",
            "uUnderwaterParams",
            "uUnderwaterOptics",
            "uDisplacerCount",
            "uDisplacerRect0",
            "uDisplacerRect1",
            "uDisplacerRect2",
            "uDisplacerRect3",
            "uDisplacerWakes",
        )

        GlesShaderProgramId.WEATHER_PRECIP -> listOf(
            "uViewProj",
            "uCameraPos",
            "uVolumeSize",
            "uTime",
            "uDensity",
            "uKind",
            "uFallSpeed",
            "uWindDrift",
            "uDropSize",
            "uSwayAmp",
            "uTint",
            "uLightningBoost",
            "uWaterHeight",
        )

        else -> null
    }

    override fun requiredEs3Uniforms(id: GlesShaderProgramId): List<String>? = when (id) {
        GlesShaderProgramId.SKY -> listOf("uLinearOutput")

        GlesShaderProgramId.TERRAIN -> listOf(
            "uDetailArray",
            "uNormalArray",
            "uMrArray",
            "uEmissiveArray",
            "uNormalUse",
            "uMrUse",
            "uEmissiveUse",
            "uMetallicFactors",
            "uRoughnessFactors",
            "uNormalScales",
            "uOcclusionStrengths",
            "uUseTriplanar",
            "uTriplanarFadeParams",
            "uLightViewProj",
            "uLightViewProjFar",
            "uShadowMap",
            "uShadowParams",
            "uShadowCascadeBounds",
            "uShadowBiasParams",
            "uLinearOutput",
            "uProjCount",
            "uProjMap0",
            "uProjMap1",
            "uIblEnvMap",
            "uBrdfLut",
            "uIblSh",
            "uIblParams",
            "uWaterClipZ",
        )

        GlesShaderProgramId.WATER -> listOf(
            "uLinearOutput",
            "uRefractionColorMap",
            "uRefractionDepthMap",
            "uPlanarReflectionMap",
            "uWaterPassFlags",
            "uRefractionParams",
            "uViewportNearFar",
            "uViewMatrix",
            "uLightViewProj",
            "uLightViewProjFar",
            "uShadowMap",
            "uShadowParams",
            "uShadowCascadeBounds",
            "uShadowBiasParams",
        )

        GlesShaderProgramId.WEATHER_PRECIP -> listOf("uLinearOutput")

        else -> null
    }
}
