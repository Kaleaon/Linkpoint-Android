package app.linkpoint.viewer.world

import app.linkpoint.core.scene.GovernorDegradationPriority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedGraphicsPresetPinningTest {

    private fun baseSnapshot(
        basePresetLevel: Int = 5,
        anisotropyLevel: Float = 8f,
        terrainTriplanarEnabled: Boolean = false,
        volumetricCloudsEnabled: Boolean = true,
        softShadowPcssEnabled: Boolean = true,
        effectsBudgetTier: EffectsBudgetTier = EffectsBudgetTier.ULTRA,
        governorDegradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
    ): GraphicsQualitySnapshot = GraphicsQualitySnapshot(
        drawDistanceMeters = 192f,
        maxDrawnObjects = 2000,
        lodFactor = 1.75f,
        dynamicResolutionEnabled = false,
        shadowDetail = 2,
        shadowResolutionScale = 1.25f,
        glowOn = true,
        dynamicSkyIbl = true,
        gpuSkinningEnabled = true,
        vramBudgetMb = 512,
        maxAvatarComplexity = 250_000,
        antiAliasingMode = AntiAliasingMode.TAA,
        basePresetLevel = basePresetLevel,
        anisotropyLevel = anisotropyLevel,
        terrainTriplanarEnabled = terrainTriplanarEnabled,
        volumetricCloudsEnabled = volumetricCloudsEnabled,
        softShadowPcssEnabled = softShadowPcssEnabled,
        effectsBudgetTier = effectsBudgetTier,
        governorDegradationPriority = governorDegradationPriority,
    )

    @Test
    fun codecRoundTripsBasePresetLevelAndPromotedFeatureFields() {
        val snapshot = baseSnapshot()
        val saved = SavedGraphicsPreset(
            name = "Custom High",
            snapshot = snapshot,
        )

        val encoded = SavedGraphicsPresetCodec.encode(listOf(saved))
        val decoded = SavedGraphicsPresetCodec.decode(encoded)

        assertEquals(1, decoded.size)
        val restored = decoded.single().snapshot
        assertEquals(5, restored.basePresetLevel)
        assertEquals(8f, restored.anisotropyLevel, 0.001f)
        assertFalse(restored.terrainTriplanarEnabled)
        assertTrue(restored.volumetricCloudsEnabled)
        assertTrue(restored.softShadowPcssEnabled)
        assertEquals(EffectsBudgetTier.ULTRA, restored.effectsBudgetTier)
        assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, restored.governorDegradationPriority)
        assertTrue(snapshot.approxEquals(restored))
    }

    @Test
    fun codecDecodesLegacyJsonWithoutNewFieldsUsingFallbackDefaults() {
        val legacyJson = """
            [
              {
                "name": "Legacy High",
                "draw": 256.0,
                "objs": 2200,
                "lod": 2.0,
                "dynRes": false,
                "shadows": 2,
                "shadowScale": 1.25,
                "glow": true,
                "bounce": 1,
                "adaptExp": true,
                "skyIbl": true,
                "gpuSkin": true,
                "vram": 512,
                "arc": 250000,
                "aa": "taa",
                "ssao": "high",
                "ssr": true,
                "maxTexDim": 1024
              }
            ]
        """.trimIndent()

        val decoded = SavedGraphicsPresetCodec.decode(legacyJson)
        assertEquals(1, decoded.size)
        val snapshot = decoded.single().snapshot

        assertTrue("Expected legacy high snapshot to resolve basePresetLevel >= 4", snapshot.basePresetLevel >= 4)
        assertEquals(
            RenderSettingBounds.defaultAnisotropyForPresetLevel(snapshot.basePresetLevel),
            snapshot.anisotropyLevel,
            0.001f,
        )
        assertEquals(
            RenderSettingBounds.defaultTerrainTriplanarForPresetLevel(snapshot.basePresetLevel),
            snapshot.terrainTriplanarEnabled,
        )
        assertEquals(
            RenderSettingBounds.defaultVolumetricCloudsForPresetLevel(snapshot.basePresetLevel),
            snapshot.volumetricCloudsEnabled,
        )
        assertEquals(
            RenderSettingBounds.defaultSoftShadowPcssForPresetLevel(snapshot.basePresetLevel),
            snapshot.softShadowPcssEnabled,
        )
        assertEquals(
            EffectsBudgetTier.forPresetLevel(snapshot.basePresetLevel),
            snapshot.effectsBudgetTier,
        )
        assertEquals(GovernorDegradationPriority.DEFAULT, snapshot.governorDegradationPriority)
    }

    @Test
    fun clampedNormalizesBasePresetLevelAndAnisotropyBounds() {
        val raw = baseSnapshot(
            basePresetLevel = 99,
            anisotropyLevel = 16f,
        ).clamped()

        assertEquals(RenderSettingBounds.MAX_BASE_PRESET_LEVEL, raw.basePresetLevel)
        assertEquals(RenderSettingBounds.MAX_ANISOTROPY_LEVEL, raw.anisotropyLevel, 0.001f)
    }

    @Test
    fun codecIgnoresUnknownKeysAndSkipsCorruptEntriesWhileDecodingValidSiblings() {
        val payload = """
            [
              {"name": "Corrupt", "draw": "not-a-number"},
              {"name": "Valid Preset", "draw": 192.0, "unknownExtra": true, "basePreset": null}
            ]
        """.trimIndent()
        val decoded = SavedGraphicsPresetCodec.decode(payload)
        assertEquals(1, decoded.size)
        assertEquals("Valid Preset", decoded.single().name)
        assertEquals(192f, decoded.single().snapshot.drawDistanceMeters, 0.001f)
        assertEquals(GovernorDegradationPriority.DEFAULT, decoded.single().snapshot.governorDegradationPriority)
    }

    @Test
    fun codecFallsBackToDefaultForNullOrUnknownGovernorPriorityAndRespectsScopes() {
        val payload = """
            [
              {"name": "Null Priority", "draw": 128.0, "governorPriority": null},
              {"name": "Unknown Priority", "draw": 128.0, "governorPriority": "unsupported_mode"},
              {"name": "Protect World", "draw": 128.0, "governorPriority": "protect_world"}
            ]
        """.trimIndent()
        val decoded = SavedGraphicsPresetCodec.decode(payload)
        assertEquals(3, decoded.size)
        assertEquals(GovernorDegradationPriority.DEFAULT, decoded[0].snapshot.governorDegradationPriority)
        assertEquals(GovernorDegradationPriority.DEFAULT, decoded[1].snapshot.governorDegradationPriority)
        assertEquals(GovernorDegradationPriority.PROTECT_WORLD, decoded[2].snapshot.governorDegradationPriority)

        val protectAvatars = baseSnapshot(governorDegradationPriority = GovernorDegradationPriority.PROTECT_AVATARS)
        val protectWorld = baseSnapshot(governorDegradationPriority = GovernorDegradationPriority.PROTECT_WORLD)
        assertFalse(protectAvatars.approxEqualsWorld(protectWorld))
        assertFalse(protectAvatars.approxEquals(protectWorld, scope = GraphicsPresetApplyScope.ALL))
        assertFalse(protectAvatars.approxEquals(protectWorld, scope = GraphicsPresetApplyScope.WORLD_ONLY))
        assertTrue(protectAvatars.approxEqualsAvatar(protectWorld))
        assertTrue(protectAvatars.approxEquals(protectWorld, scope = GraphicsPresetApplyScope.AVATAR_ONLY))
    }
}
