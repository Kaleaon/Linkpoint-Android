package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarQualityContractsTest {
    @Test
    fun `RenderSettingBounds clamps avatar quality settings and handles match-world and auto sentinels`() {
        assertEquals(0f, RenderSettingBounds.clampAvatarLodFactor(0f), 0f)
        assertEquals(0f, RenderSettingBounds.clampAvatarLodFactor(-1f), 0f)
        assertEquals(0f, RenderSettingBounds.clampAvatarLodFactor(Float.NaN), 0f)
        assertEquals(0.5f, RenderSettingBounds.clampAvatarLodFactor(0.1f), 0f)
        assertEquals(1.75f, RenderSettingBounds.clampAvatarLodFactor(1.75f), 0f)
        assertEquals(4.0f, RenderSettingBounds.clampAvatarLodFactor(9.0f), 0f)

        assertEquals(0f, RenderSettingBounds.clampAvatarDrawDistance(0f), 0f)
        assertEquals(0f, RenderSettingBounds.clampAvatarDrawDistance(-20f), 0f)
        assertEquals(0f, RenderSettingBounds.clampAvatarDrawDistance(Float.NaN), 0f)
        assertEquals(16f, RenderSettingBounds.clampAvatarDrawDistance(5f), 0f)
        assertEquals(64f, RenderSettingBounds.clampAvatarDrawDistance(64f), 0f)
        assertEquals(512f, RenderSettingBounds.clampAvatarDrawDistance(999f), 0f)

        assertEquals(
            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
            RenderSettingBounds.clampMaxAttachmentsPerAvatar(-1),
        )
        assertEquals(
            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
            RenderSettingBounds.clampMaxAttachmentsPerAvatar(-99),
        )
        assertEquals(
            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED,
            RenderSettingBounds.clampMaxAttachmentsPerAvatar(0),
        )
        assertEquals(16, RenderSettingBounds.clampMaxAttachmentsPerAvatar(16))
        assertEquals(64, RenderSettingBounds.clampMaxAttachmentsPerAvatar(200))
    }

    @Test
    fun `GraphicsQualitySnapshot clamped and approxEquals respect avatar quality fields`() {
        val base = GraphicsQualitySnapshot(
            drawDistanceMeters = 128f,
            maxDrawnObjects = 512,
            lodFactor = 1.5f,
            dynamicResolutionEnabled = true,
            shadowDetail = 2,
            shadowResolutionScale = 1f,
            glowOn = true,
            bounceLightLevel = 1,
            adaptiveExposure = true,
            dynamicSkyIbl = true,
            gpuSkinningEnabled = true,
            vramBudgetMb = 512,
            maxAvatarComplexity = 100_000,
            avatarLodFactor = 1.0f,
            avatarPbrMaterialsMode = AvatarPbrMaterialsMode.BASE_COLOR_ONLY,
            avatarDrawDistanceMeters = 64f,
            maxAttachmentsPerAvatar = 20,
        )
        assertTrue(base.approxEquals(base.copy()))
        assertFalse(base.approxEquals(base.copy(avatarLodFactor = 2.0f)))
        assertFalse(base.approxEquals(base.copy(avatarPbrMaterialsMode = AvatarPbrMaterialsMode.OFF)))
        assertFalse(base.approxEquals(base.copy(avatarDrawDistanceMeters = 96f)))
        assertFalse(base.approxEquals(base.copy(maxAttachmentsPerAvatar = 12)))

        val unclamped = base.copy(
            avatarLodFactor = 99f,
            avatarDrawDistanceMeters = 999f,
            maxAttachmentsPerAvatar = 999,
        ).clamped()
        assertEquals(RenderSettingBounds.MAX_AVATAR_LOD_FACTOR, unclamped.avatarLodFactor, 0f)
        assertEquals(RenderSettingBounds.MAX_AVATAR_DRAW_DISTANCE_METERS, unclamped.avatarDrawDistanceMeters, 0f)
        assertEquals(RenderSettingBounds.MAX_MAX_ATTACHMENTS_PER_AVATAR, unclamped.maxAttachmentsPerAvatar)
    }

    @Test
    fun `SavedGraphicsPresetCodec round-trips new avatar quality fields and defaults legacy payloads`() {
        val preset = SavedGraphicsPreset(
            name = "Crowd Safe",
            snapshot = GraphicsQualitySnapshot(
                drawDistanceMeters = 128f,
                maxDrawnObjects = 450,
                lodFactor = 2.0f,
                dynamicResolutionEnabled = true,
                shadowDetail = 1,
                shadowResolutionScale = 1f,
                glowOn = true,
                bounceLightLevel = 0,
                adaptiveExposure = false,
                dynamicSkyIbl = true,
                gpuSkinningEnabled = true,
                vramBudgetMb = 512,
                maxAvatarComplexity = 80_000,
                avatarLodFactor = 0.75f,
                avatarPbrMaterialsMode = AvatarPbrMaterialsMode.BASE_COLOR_ONLY,
                avatarDrawDistanceMeters = 48f,
                maxAttachmentsPerAvatar = 14,
            ),
        )
        val encoded = SavedGraphicsPresetCodec.encode(listOf(preset))
        val decoded = SavedGraphicsPresetCodec.decode(encoded)
        assertEquals(1, decoded.size)
        val snap = decoded.single().snapshot
        assertEquals(0.75f, snap.avatarLodFactor, 1e-4f)
        assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, snap.avatarPbrMaterialsMode)
        assertEquals(48f, snap.avatarDrawDistanceMeters, 1e-4f)
        assertEquals(14, snap.maxAttachmentsPerAvatar)

        val legacyJson = """
            [{
              "name": "Legacy",
              "savedAtMs": 12345,
              "drawDistanceMeters": 96.0,
              "maxDrawnObjects": 300,
              "lodFactor": 1.25,
              "dynamicResolutionEnabled": true,
              "shadowDetail": 1,
              "shadowResolutionScale": 1.0,
              "glowOn": true,
              "bounceLightLevel": 0,
              "adaptiveExposure": false,
              "dynamicSkyIbl": true,
              "gpuSkinningEnabled": true,
              "vramBudgetMb": 256,
              "maxAvatarComplexity": 60000
            }]
        """.trimIndent()
        val legacyDecoded = SavedGraphicsPresetCodec.decode(legacyJson).single().snapshot
        assertEquals(RenderSettingBounds.DEFAULT_AVATAR_LOD_FACTOR, legacyDecoded.avatarLodFactor, 0f)
        assertEquals(AvatarPbrMaterialsMode.DEFAULT, legacyDecoded.avatarPbrMaterialsMode)
        assertEquals(RenderSettingBounds.DEFAULT_AVATAR_DRAW_DISTANCE_METERS, legacyDecoded.avatarDrawDistanceMeters, 0f)
        assertEquals(RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO, legacyDecoded.maxAttachmentsPerAvatar)
    }
}
