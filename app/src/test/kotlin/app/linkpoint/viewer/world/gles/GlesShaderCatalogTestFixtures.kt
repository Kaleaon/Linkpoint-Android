package app.linkpoint.viewer.world.gles

/** Domain-scoped fixture provider for a disjoint subset of [GlesShaderProgramId] programs. */
internal interface GlesShaderUniformFixtureGroup {
    val programIds: Set<GlesShaderProgramId>
    fun requiredUniforms(id: GlesShaderProgramId): List<String>?
    fun requiredEs3Uniforms(id: GlesShaderProgramId): List<String>?
}

/**
 * Thin delegating facade over domain-grouped GLES shader uniform test fixtures:
 * - [GlesEnvironmentShaderTestFixtures] (`SKY`, `TERRAIN`, `WATER`, `WEATHER_PRECIP`)
 * - [GlesSurfaceAndAvatarShaderTestFixtures] (`PRIM_LIT`, `PRIM_UNLIT`, `RIGGED_MESH`, `AVATAR_SILHOUETTE`, `HUD`, `PARTICLE`)
 * - [GlesShadowAndPostShaderTestFixtures] (`GOD_RAYS`, `POST_BLOOM`, `SHADOW_*`)
 */
internal object GlesShaderCatalogTestFixtures {
    internal val fixtureGroups: List<GlesShaderUniformFixtureGroup> = listOf(
        GlesEnvironmentShaderTestFixtures,
        GlesSurfaceAndAvatarShaderTestFixtures,
        GlesShadowAndPostShaderTestFixtures,
    )

    private val groupByProgramId: Map<GlesShaderProgramId, GlesShaderUniformFixtureGroup> = buildMap {
        for (group in fixtureGroups) {
            for (id in group.programIds) {
                val previous = put(id, group)
                check(previous == null) {
                    "Duplicate GLES shader fixture ownership for $id: ${previous!!::class.simpleName} and ${group::class.simpleName}"
                }
            }
        }
        val missing = GlesShaderProgramId.entries.filterNot { containsKey(it) }
        check(missing.isEmpty()) {
            "Missing GLES shader fixture coverage for: $missing"
        }
    }

    fun requiredUniforms(id: GlesShaderProgramId): List<String> = requireNotNull(
        groupByProgramId.getValue(id).requiredUniforms(id),
    ) {
        "Fixture group ${groupByProgramId.getValue(id)::class.simpleName} did not provide requiredUniforms for $id"
    }

    /** Additional uniforms required only on OpenGL ES 3.0 (PBR maps, KHR transforms, shadow PCF, and linear HDR routing). */
    fun requiredEs3Uniforms(id: GlesShaderProgramId): List<String> = requireNotNull(
        groupByProgramId.getValue(id).requiredEs3Uniforms(id),
    ) {
        "Fixture group ${groupByProgramId.getValue(id)::class.simpleName} did not provide requiredEs3Uniforms for $id"
    }
}
