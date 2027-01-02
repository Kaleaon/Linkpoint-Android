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
    fun matchingWorldPresetIgnoresAvatarControlsAndExcludesAntiAliasingOnOpenGlEs() {
        val base = GraphicsPreset.HIGH.toSnapshot()
        val withCustomAvatars = base.copy(
            gpuSkinningEnabled = !base.gpuSkinningEnabled,
            maxAvatarComplexity = 75_000,
            maxNonImpostorAvatars = 6,
            avatarLodFactor = 2.0f,
            avatarPbrMaterialsMode = AvatarPbrMaterialsMode.OFF,
            avatarDrawDistanceMeters = 48f,
            maxAttachmentsPerAvatar = 12,
            avatarPhysicsDetail = 0.25f,
        )

        assertNull(WorldRenderOptimization.matchingPreset(withCustomAvatars))
        assertEquals(
            GraphicsPreset.HIGH,
            WorldRenderOptimization.matchingWorldPreset(
                snapshot = withCustomAvatars,
                activeBackend = RenderEngineBackend.FILAMENT,
            ),
        )

        val differingAa = if (base.antiAliasingMode == AntiAliasingMode.NONE) {
            AntiAliasingMode.MSAA_4X
        } else {
            AntiAliasingMode.NONE
        }
        val withDifferentAa = withCustomAvatars.copy(antiAliasingMode = differingAa)

        assertNull(
            "Filament must treat differing anti-aliasing as customized",
            WorldRenderOptimization.matchingWorldPreset(
                snapshot = withDifferentAa,
                activeBackend = RenderEngineBackend.FILAMENT,
            ),
        )
        assertEquals(
            "OpenGL ES must exclude anti-aliasing when matching world presets",
            GraphicsPreset.HIGH,
            WorldRenderOptimization.matchingWorldPreset(
                snapshot = withDifferentAa,
                activeBackend = RenderEngineBackend.OPENGL_ES,
            ),
        )

        for (priority in listOf(
            app.linkpoint.core.scene.GovernorDegradationPriority.PROTECT_AVATARS,
            app.linkpoint.core.scene.GovernorDegradationPriority.PROTECT_WORLD,
        )) {
            val withCustomPriority = base.copy(governorDegradationPriority = priority)
            assertEquals(
                "matchingWorldPreset must ignore governorDegradationPriority ($priority)",
                GraphicsPreset.HIGH,
                WorldRenderOptimization.matchingWorldPreset(
                    snapshot = withCustomPriority,
                    activeBackend = RenderEngineBackend.FILAMENT,
                ),
            )
            assertNull(
                "ALL-scope matchingPreset must reject differing governorDegradationPriority ($priority)",
                WorldRenderOptimization.matchingPreset(
                    snapshot = withCustomPriority,
                    scope = GraphicsPresetApplyScope.ALL,
                ),
            )
        }
    }

    @Test
    fun textureCapAwareMatchingMatchesPresetsAboveCapAndRejectsManualOverrideBelowCap() {
        val presetsAbove256 = listOf(
            GraphicsPreset.LOW_MID,
            GraphicsPreset.MID,
            GraphicsPreset.MID_HIGH,
            GraphicsPreset.HIGH,
            GraphicsPreset.HIGH_ULTRA,
            GraphicsPreset.ULTRA,
        )
        for (preset in presetsAbove256) {
            val clamped256 = preset.toSnapshot().copy(maxTextureDimension = 256)
            assertNull(
                "Strict matching without cap must reject clamped 256px snapshot for ${preset.name}",
                WorldRenderOptimization.matchingPreset(clamped256),
            )
            assertEquals(
                "matchingPreset with 256px cap must match ${preset.name}",
                preset,
                WorldRenderOptimization.matchingPreset(
                    clamped256,
                    maxAllowedTextureDimension = 256,
                ),
            )
            assertEquals(
                "matchingWorldPreset with 256px cap must match ${preset.name}",
                preset,
                WorldRenderOptimization.matchingWorldPreset(
                    clamped256,
                    maxAllowedTextureDimension = 256,
                ),
            )
            assertEquals(
                "nearestPresetLevel with 256px cap must return ${preset.name} level",
                preset.level,
                WorldRenderOptimization.nearestPresetLevel(
                    clamped256,
                    maxAllowedTextureDimension = 256,
                ),
            )
            assertEquals(
                "distanceScore with 256px cap must be 0 for ${preset.name}",
                0f,
                GraphicsPresetMatching.distanceScore(
                    preset = preset,
                    snapshot = clamped256,
                    maxAllowedTextureDimension = 256,
                ),
                0.0001f,
            )

            val lowered128 = preset.toSnapshot().copy(maxTextureDimension = 128)
            assertNull(
                "Manual override to 128px below 256px cap must resolve to Custom for ${preset.name}",
                WorldRenderOptimization.matchingPreset(
                    lowered128,
                    maxAllowedTextureDimension = 256,
                ),
            )
            assertNull(
                "Manual override to 128px below 256px cap must resolve to Custom in world preset for ${preset.name}",
                WorldRenderOptimization.matchingWorldPreset(
                    lowered128,
                    maxAllowedTextureDimension = 256,
                ),
            )
            assertTrue(
                "distanceScore must penalize 128px override below 256px cap for ${preset.name}",
                GraphicsPresetMatching.distanceScore(
                    preset = preset,
                    snapshot = lowered128,
                    maxAllowedTextureDimension = 256,
                ) > 0f,
            )
        }

        val presetsAbove512 = listOf(
            GraphicsPreset.HIGH,
            GraphicsPreset.HIGH_ULTRA,
            GraphicsPreset.ULTRA,
        )
        for (preset in presetsAbove512) {
            val clamped512 = preset.toSnapshot().copy(maxTextureDimension = 512)
            assertNull(
                "Strict matching without cap must reject clamped 512px snapshot for ${preset.name}",
                WorldRenderOptimization.matchingPreset(clamped512),
            )
            assertEquals(
                "matchingPreset with 512px cap must match ${preset.name}",
                preset,
                WorldRenderOptimization.matchingPreset(
                    clamped512,
                    maxAllowedTextureDimension = 512,
                ),
            )
            assertEquals(
                "matchingWorldPreset with 512px cap must match ${preset.name}",
                preset,
                WorldRenderOptimization.matchingWorldPreset(
                    clamped512,
                    maxAllowedTextureDimension = 512,
                ),
            )
            assertEquals(
                "nearestPresetLevel with 512px cap must return ${preset.name} level",
                preset.level,
                WorldRenderOptimization.nearestPresetLevel(
                    clamped512,
                    maxAllowedTextureDimension = 512,
                ),
            )

            val lowered128 = preset.toSnapshot().copy(maxTextureDimension = 128)
            assertNull(
                "Manual override to 128px below 512px cap must resolve to Custom for ${preset.name}",
                WorldRenderOptimization.matchingPreset(
                    lowered128,
                    maxAllowedTextureDimension = 512,
                ),
            )
        }
    }
}
