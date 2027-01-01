package app.linkpoint.viewer.world.gles

/**
 * Required shader uniform expectations for surface, avatar, HUD, and particle GLES programs
 * (`PRIM_LIT`, `PRIM_UNLIT`, `RIGGED_MESH`, `AVATAR_SILHOUETTE`, `HUD`, and `PARTICLE`).
 */
object GlesSurfaceAndAvatarShaderTestFixtures : GlesShaderUniformFixtureGroup {
    private val litPbrEs3Uniforms: List<String> = listOf(
        "uNormalMap",
        "uMetallicRoughnessMap",
        "uEmissiveMap",
        "uOcclusionMap",
        "uPbrParams",
        "uPbrMapFlags",
        "uPbrMapFlipY",
        "uNormalScale",
        "uOcclusionStrength",
        "uClearCoatParams",
        "uSheenParams",
        "uKhrNormalXform",
        "uKhrNormalRot",
        "uKhrMrXform",
        "uKhrMrRot",
        "uKhrEmissiveXform",
        "uKhrEmissiveRot",
        "uKhrOcclusionXform",
        "uKhrOcclusionRot",
        "uLegacyNormalUv",
        "uLegacySpecularMode",
        "uSpecColor",
        "uSpecExp",
        "uEnvIntensity",
        "uLightViewProj",
        "uLightViewProjFar",
        "uShadowMap",
        "uShadowParams",
        "uShadowCascadeBounds",
        "uShadowBiasParams",
        "uProjCount",
        "uProjMap0",
        "uProjMap1",
        "uIblEnvMap",
        "uBrdfLut",
        "uIblSh",
        "uIblParams",
        "uWaterClipZ",
    )

    private val litExtPbrEs3Uniforms: List<String> = litPbrEs3Uniforms + listOf(
        "uClearcoatMap",
        "uClearcoatNormalMap",
        "uSheenMap",
        "uAnisotropyMap",
        "uExtMapFlags",
        "uExtMapFlipY",
        "uExtChannelParams",
        "uAnisotropyParams",
        "uIridescenceParams",
        "uKhrClearcoatXform",
        "uKhrClearcoatRot",
        "uKhrClearcoatNormalXform",
        "uKhrClearcoatNormalRot",
        "uKhrSheenXform",
        "uKhrSheenRot",
        "uKhrAnisotropyXform",
        "uKhrAnisotropyRot",
    )

    override val programIds: Set<GlesShaderProgramId> = setOf(
        GlesShaderProgramId.PRIM_LIT,
        GlesShaderProgramId.PRIM_LIT_EXT,
        GlesShaderProgramId.PRIM_UNLIT,
        GlesShaderProgramId.RIGGED_MESH,
        GlesShaderProgramId.RIGGED_MESH_EXT,
        GlesShaderProgramId.AVATAR_SILHOUETTE,
        GlesShaderProgramId.HUD,
        GlesShaderProgramId.PARTICLE,
    )

    override fun requiredUniforms(id: GlesShaderProgramId): List<String>? = when (id) {
        GlesShaderProgramId.PRIM_LIT,
        GlesShaderProgramId.PRIM_LIT_EXT,
        -> listOf(
            "uViewProj",
            "uModel",
            "uTex",
            "uTexFlipY",
            "uKhrBaseXform",
            "uKhrBaseRot",
            "uColor",
            "uUvTransform",
            "uUvRot",
            "uAlphaCutoff",
            "uGlow",
            "uFullbright",
            "uPremulAlpha",
            "uEmissiveFactor",
            "uEmissiveMask",
            "uLightDir",
            "uLightColor",
            "uAmbientColor",
            "uLightCount",
            "uFogColor",
            "uFogDensity",
            "uFogHeightFalloff",
            "uFogInscatterColor",
            "uBloomStrength",
            "uToneMapEnabled",
            "uWaterHeight",
            "uWaterFogColor",
            "uWaterFogDensity",
            "uWaterFogKS",
            "uCameraPos",
        )

        GlesShaderProgramId.PRIM_UNLIT -> listOf(
            "uViewProj",
            "uModel",
            "uTex",
            "uTexFlipY",
            "uColor",
            "uUvTransform",
            "uUvRot",
            "uAlphaCutoff",
            "uGlow",
            "uPremulAlpha",
            "uFogColor",
            "uFogDensity",
            "uFogHeightFalloff",
            "uBloomStrength",
            "uToneMapEnabled",
            "uWaterHeight",
            "uWaterFogColor",
            "uWaterFogDensity",
            "uWaterFogKS",
            "uCameraPos",
        )

        GlesShaderProgramId.RIGGED_MESH,
        GlesShaderProgramId.RIGGED_MESH_EXT,
        -> listOf(
            "uViewProj",
            "uModel",
            "uBones",
            "uTex",
            "uTexFlipY",
            "uKhrBaseXform",
            "uKhrBaseRot",
            "uColor",
            "uUvTransform",
            "uUvRot",
            "uAlphaCutoff",
            "uGlow",
            "uFullbright",
            "uPremulAlpha",
            "uEmissiveFactor",
            "uEmissiveMask",
            "uLightDir",
            "uLightColor",
            "uAmbientColor",
            "uLightCount",
            "uFogColor",
            "uFogDensity",
            "uFogHeightFalloff",
            "uFogInscatterColor",
            "uBloomStrength",
            "uToneMapEnabled",
            "uWaterHeight",
            "uWaterFogColor",
            "uWaterFogDensity",
            "uWaterFogKS",
            "uCameraPos",
        )

        GlesShaderProgramId.AVATAR_SILHOUETTE -> listOf(
            "uViewProj",
            "uModel",
            "uBones",
            "uCameraPos",
            "uSilhouetteColor",
            "uFillColor",
            "uSilhouetteParams",
            "uRevealParams",
            "uPremulAlpha",
        )

        GlesShaderProgramId.HUD -> listOf(
            "uOrthoProj",
            "uModel",
            "uTex",
            "uTexFlipY",
            "uEmissiveMap",
            "uPbrMapFlipY",
            "uColor",
            "uUvTransform",
            "uUvRot",
            "uAlphaCutoff",
            "uBlendAlpha",
            "uKhrBaseXform",
            "uKhrBaseRot",
            "uEmissiveFactor",
            "uKhrEmissiveXform",
            "uKhrEmissiveRot",
            "uGlow",
        )

        GlesShaderProgramId.PARTICLE -> listOf(
            "uViewProj",
            "uTex",
            "uTexFlipY",
            "uParticleFogMode",
            "uLightDir",
            "uLightColor",
            "uAmbientColor",
            "uBloomStrength",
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

        else -> null
    }

    override fun requiredEs3Uniforms(id: GlesShaderProgramId): List<String>? = when (id) {
        GlesShaderProgramId.PRIM_LIT -> litPbrEs3Uniforms

        GlesShaderProgramId.PRIM_LIT_EXT -> litExtPbrEs3Uniforms

        GlesShaderProgramId.PRIM_UNLIT -> listOf("uWaterClipZ")

        GlesShaderProgramId.RIGGED_MESH -> litPbrEs3Uniforms

        GlesShaderProgramId.RIGGED_MESH_EXT -> litExtPbrEs3Uniforms

        GlesShaderProgramId.AVATAR_SILHOUETTE -> listOf("uLinearOutput")

        GlesShaderProgramId.HUD -> emptyList()

        GlesShaderProgramId.PARTICLE -> listOf(
            "uLinearOutput",
            "uSceneDepthMap",
            "uUseSceneDepth",
            "uViewportNearFar",
            "uSoftFadeDistance",
            "uLightCount",
            "uLightPosRange",
            "uLightColorInt",
        )

        else -> null
    }
}
