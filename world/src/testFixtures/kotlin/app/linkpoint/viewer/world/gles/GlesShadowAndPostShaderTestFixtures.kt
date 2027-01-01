package app.linkpoint.viewer.world.gles

/**
 * Required shader uniform expectations for shadow-depth and post-processing GLES programs
 * (`GOD_RAYS`, `POST_BLOOM`, `SHADOW_DEPTH`, `SHADOW_RIGGED`, `SHADOW_DEPTH_MASKED`,
 * and `SHADOW_RIGGED_MASKED`).
 */
object GlesShadowAndPostShaderTestFixtures : GlesShaderUniformFixtureGroup {
    override val programIds: Set<GlesShaderProgramId> = setOf(
        GlesShaderProgramId.GOD_RAYS,
        GlesShaderProgramId.POST_BLOOM,
        GlesShaderProgramId.SHADOW_DEPTH,
        GlesShaderProgramId.SHADOW_RIGGED,
        GlesShaderProgramId.SHADOW_DEPTH_MASKED,
        GlesShaderProgramId.SHADOW_RIGGED_MASKED,
    )

    override fun requiredUniforms(id: GlesShaderProgramId): List<String>? = when (id) {
        GlesShaderProgramId.GOD_RAYS -> listOf(
            "uSunScreenPos",
            "uRayColor",
            "uRayStrength",
            "uTime",
            "uAspect",
        )

        GlesShaderProgramId.POST_BLOOM -> listOf(
            "uSceneTex",
            "uBloomTex",
            "uDepthTex",
            "uDofTex",
            "uTexelSize",
            "uPassMode",
            "uBloomThreshold",
            "uBloomStrength",
            "uExposure",
            "uToneMapper",
            "uGradeExposureEv",
            "uContrast",
            "uSaturation",
            "uWhiteBalance",
            "uShadowsBalance",
            "uMidtonesBalance",
            "uHighlightsBalance",
            "uThreeWayRanges",
            "uDofEnabled",
            "uDofFocusDistance",
            "uDofCocScale",
            "uCameraNearFar",
            "uSplitWipeParams",
            "uRefToneMapper",
            "uRefGradeExposureEv",
            "uRefContrast",
            "uRefSaturation",
            "uRefWhiteBalance",
            "uRefShadowsBalance",
            "uRefMidtonesBalance",
            "uRefHighlightsBalance",
            "uRefThreeWayRanges",
            "uRefVignetteParams",
        )

        GlesShaderProgramId.SHADOW_DEPTH -> listOf("uLightViewProj", "uModel")

        GlesShaderProgramId.SHADOW_RIGGED -> listOf("uLightViewProj", "uModel", "uBones")

        GlesShaderProgramId.SHADOW_DEPTH_MASKED -> listOf(
            "uLightViewProj",
            "uModel",
            "uUvTransform",
            "uUvRot",
            "uTex",
            "uColor",
            "uTexFlipY",
            "uAlphaCutoff",
            "uKhrBaseXform",
            "uKhrBaseRot",
        )

        GlesShaderProgramId.SHADOW_RIGGED_MASKED -> listOf(
            "uLightViewProj",
            "uModel",
            "uBones",
            "uUvTransform",
            "uUvRot",
            "uTex",
            "uColor",
            "uTexFlipY",
            "uAlphaCutoff",
            "uKhrBaseXform",
            "uKhrBaseRot",
        )

        else -> null
    }

    override fun requiredEs3Uniforms(id: GlesShaderProgramId): List<String>? = when (id) {
        GlesShaderProgramId.GOD_RAYS -> listOf("uLinearOutput")
        GlesShaderProgramId.POST_BLOOM -> emptyList()
        GlesShaderProgramId.SHADOW_DEPTH -> emptyList()
        GlesShaderProgramId.SHADOW_RIGGED -> emptyList()
        GlesShaderProgramId.SHADOW_DEPTH_MASKED -> emptyList()
        GlesShaderProgramId.SHADOW_RIGGED_MASKED -> emptyList()
        else -> null
    }
}
