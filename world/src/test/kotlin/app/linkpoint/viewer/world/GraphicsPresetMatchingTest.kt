package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class GraphicsPresetMatchingTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun exactPresetSnapshotsShortCircuitToOwnLevelAcrossAllScopes() {
        for (preset in GraphicsPreset.entries) {
            val snap = preset.toSnapshot()
            assertEquals(preset.level, GraphicsPresetMatching.nearestPresetLevel(snap, scope = GraphicsPresetApplyScope.ALL))
            assertEquals(preset.level, GraphicsPresetMatching.nearestPresetLevel(snap, scope = GraphicsPresetApplyScope.WORLD_ONLY))
            assertEquals(
                GraphicsPresetMatching.matchingPreset(snap, scope = GraphicsPresetApplyScope.AVATAR_ONLY)?.level,
                GraphicsPresetMatching.nearestPresetLevel(snap, scope = GraphicsPresetApplyScope.AVATAR_ONLY),
            )
            assertEquals(0f, GraphicsPresetMatching.distanceScore(preset, snap, scope = GraphicsPresetApplyScope.ALL), 0.0001f)
        }
    }

    @Test
    fun changingAnyPreviouslyOmittedWorldFieldChangesWorldAndAllDistanceScoresOnly() {
        val basePreset = GraphicsPreset.MID
        val baseSnap = basePreset.toSnapshot()

        val worldMutations: List<Pair<String, GraphicsQualitySnapshot>> = listOf(
            "basePresetLevel" to baseSnap.copy(basePresetLevel = GraphicsPreset.ULTRA.level),
            "anisotropyLevel" to baseSnap.copy(anisotropyLevel = 8f),
            "terrainTriplanarEnabled" to baseSnap.copy(terrainTriplanarEnabled = true),
            "volumetricCloudsEnabled" to baseSnap.copy(volumetricCloudsEnabled = true),
            "softShadowPcssEnabled" to baseSnap.copy(softShadowPcssEnabled = true),
            "effectsBudgetTier" to baseSnap.copy(effectsBudgetTier = EffectsBudgetTier.ULTRA),
        )

        for ((fieldName, mutated) in worldMutations) {
            val allScore = GraphicsPresetMatching.distanceScore(basePreset, mutated, scope = GraphicsPresetApplyScope.ALL)
            val worldScore = GraphicsPresetMatching.distanceScore(basePreset, mutated, scope = GraphicsPresetApplyScope.WORLD_ONLY)
            val avatarScore = GraphicsPresetMatching.distanceScore(basePreset, mutated, scope = GraphicsPresetApplyScope.AVATAR_ONLY)

            assertTrue("Changing $fieldName must increase ALL distanceScore (was $allScore)", allScore > 0f)
            assertTrue("Changing $fieldName must increase WORLD_ONLY distanceScore (was $worldScore)", worldScore > 0f)
            assertEquals("Changing world field $fieldName must not affect AVATAR_ONLY score", 0f, avatarScore, 0.0001f)
        }
    }

    @Test
    fun changingAnyPreviouslyOmittedAvatarFieldChangesAvatarAndAllDistanceScoresOnly() {
        val basePreset = GraphicsPreset.MID
        val baseSnap = basePreset.toSnapshot()

        val avatarMutations: List<Pair<String, GraphicsQualitySnapshot>> = listOf(
            "avatarLodFactor" to baseSnap.copy(avatarLodFactor = 2.0f),
            "avatarPbrMaterialsMode" to baseSnap.copy(avatarPbrMaterialsMode = AvatarPbrMaterialsMode.OFF),
            "avatarDrawDistanceMeters" to baseSnap.copy(avatarDrawDistanceMeters = 48f),
            "maxAttachmentsPerAvatar" to baseSnap.copy(maxAttachmentsPerAvatar = 12),
        )

        for ((fieldName, mutated) in avatarMutations) {
            val allScore = GraphicsPresetMatching.distanceScore(basePreset, mutated, scope = GraphicsPresetApplyScope.ALL)
            val avatarScore = GraphicsPresetMatching.distanceScore(basePreset, mutated, scope = GraphicsPresetApplyScope.AVATAR_ONLY)
            val worldScore = GraphicsPresetMatching.distanceScore(basePreset, mutated, scope = GraphicsPresetApplyScope.WORLD_ONLY)

            assertTrue("Changing $fieldName must increase ALL distanceScore (was $allScore)", allScore > 0f)
            assertTrue("Changing $fieldName must increase AVATAR_ONLY distanceScore (was $avatarScore)", avatarScore > 0f)
            assertEquals("Changing avatar field $fieldName must not affect WORLD_ONLY score", 0f, worldScore, 0.0001f)
        }
    }

    @Test
    fun unlimitedAvatarComplexityScoresCloserToUltraThanLow() {
        val ultraUnlimited = GraphicsPreset.ULTRA.toSnapshot().copy(
            maxAvatarComplexity = RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED,
        )
        val distToUltra = GraphicsPresetMatching.distanceScore(
            GraphicsPreset.ULTRA,
            ultraUnlimited,
            scope = GraphicsPresetApplyScope.AVATAR_ONLY,
        )
        val distToLow = GraphicsPresetMatching.distanceScore(
            GraphicsPreset.LOW,
            ultraUnlimited,
            scope = GraphicsPresetApplyScope.AVATAR_ONLY,
        )
        assertTrue(
            "Unlimited ARC (0) must score closer to ULTRA ($distToUltra) than LOW ($distToLow)",
            distToUltra < distToLow,
        )
        assertEquals(
            GraphicsPreset.ULTRA.level,
            GraphicsPresetMatching.nearestPresetLevel(ultraUnlimited, scope = GraphicsPresetApplyScope.AVATAR_ONLY),
        )
        assertEquals(
            GraphicsPreset.ULTRA.level,
            GraphicsPresetMatching.nearestPresetLevel(ultraUnlimited, scope = GraphicsPresetApplyScope.ALL),
        )
    }

    @Test
    fun matchWorldAndAttachmentsSentinelsScoreAccurately() {
        val highMatchWorld = GraphicsPreset.HIGH.toSnapshot().copy(
            avatarLodFactor = RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD,
            avatarDrawDistanceMeters = RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
            maxAttachmentsPerAvatar = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
        )
        assertEquals(
            0f,
            GraphicsPresetMatching.distanceScore(
                GraphicsPreset.HIGH,
                highMatchWorld,
                scope = GraphicsPresetApplyScope.AVATAR_ONLY,
            ),
            0.0001f,
        )
        val highMatchWorldToLow = GraphicsPresetMatching.distanceScore(
            GraphicsPreset.LOW,
            highMatchWorld,
            scope = GraphicsPresetApplyScope.AVATAR_ONLY,
        )
        assertTrue(
            "Match World + Auto on HIGH must score far from LOW ($highMatchWorldToLow)",
            highMatchWorldToLow > 0.5f,
        )

        val unlimitedAttachments = GraphicsPreset.ULTRA.toSnapshot().copy(
            maxAttachmentsPerAvatar = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED,
        )
        val unlimitedToUltra = GraphicsPresetMatching.distanceScore(
            GraphicsPreset.ULTRA,
            unlimitedAttachments,
            scope = GraphicsPresetApplyScope.AVATAR_ONLY,
        )
        val unlimitedToLow = GraphicsPresetMatching.distanceScore(
            GraphicsPreset.LOW,
            unlimitedAttachments,
            scope = GraphicsPresetApplyScope.AVATAR_ONLY,
        )
        assertTrue(
            "Unlimited attachments (0) must score closer to ULTRA ($unlimitedToUltra) than LOW ($unlimitedToLow)",
            unlimitedToUltra < unlimitedToLow,
        )
        assertEquals(
            GraphicsPreset.ULTRA.level,
            GraphicsPresetMatching.nearestPresetLevel(unlimitedAttachments, scope = GraphicsPresetApplyScope.AVATAR_ONLY),
        )
    }

    @Test
    fun matchingWorldPresetIgnoresAvatarOverridesAndExcludesAntiAliasingOnOpenGlEs() {
        val customizedAvatarSnap = GraphicsPreset.HIGH.toSnapshot().copy(
            gpuSkinningEnabled = false,
            maxAvatarComplexity = 45_000,
            maxNonImpostorAvatars = 7,
            avatarLodFactor = 2.5f,
            avatarPbrMaterialsMode = AvatarPbrMaterialsMode.BASE_COLOR_ONLY,
            avatarDrawDistanceMeters = 48f,
            maxAttachmentsPerAvatar = 14,
            avatarPhysicsDetail = 0.25f,
        )
        assertEquals(
            GraphicsPreset.HIGH,
            WorldRenderOptimization.matchingWorldPreset(
                snapshot = customizedAvatarSnap,
                activeBackend = RenderEngineBackend.FILAMENT,
            ),
        )

        val mismatchedAaSnap = customizedAvatarSnap.copy(antiAliasingMode = AntiAliasingMode.NONE)
        assertNull(
            "Anti-aliasing mismatch must return null on Filament",
            WorldRenderOptimization.matchingWorldPreset(
                snapshot = mismatchedAaSnap,
                activeBackend = RenderEngineBackend.FILAMENT,
            ),
        )
        assertEquals(
            "Anti-aliasing mismatch must be ignored on OpenGL ES",
            GraphicsPreset.HIGH,
            WorldRenderOptimization.matchingWorldPreset(
                snapshot = mismatchedAaSnap,
                activeBackend = RenderEngineBackend.OPENGL_ES,
            ),
        )
    }
}
