package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarQualityContractsTest {
    @Test
    fun avatarPbrMaterialsModeParsesKeysAndDefaultsToMatchWorld() {
        assertEquals(AvatarPbrMaterialsMode.MATCH_WORLD, AvatarPbrMaterialsMode.byKey("match_world"))
        assertEquals(AvatarPbrMaterialsMode.FULL, AvatarPbrMaterialsMode.byKey("full"))
        assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, AvatarPbrMaterialsMode.byKey("base_color_only"))
        assertEquals(AvatarPbrMaterialsMode.OFF, AvatarPbrMaterialsMode.byKey("off"))
        assertEquals(AvatarPbrMaterialsMode.MATCH_WORLD, AvatarPbrMaterialsMode.byKey("unknown_key"))
        assertEquals(AvatarPbrMaterialsMode.MATCH_WORLD, AvatarPbrMaterialsMode.byKey(null))
    }

    @Test
    fun renderSettingBoundsClampAvatarQualityValues() {
        assertEquals(RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD, RenderSettingBounds.clampAvatarLodFactor(0f), 1e-4f)
        assertEquals(RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD, RenderSettingBounds.clampAvatarLodFactor(-1f), 1e-4f)
        assertEquals(RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD, RenderSettingBounds.clampAvatarLodFactor(Float.NaN), 1e-4f)
        assertEquals(0.5f, RenderSettingBounds.clampAvatarLodFactor(0.1f), 1e-4f)
        assertEquals(4.0f, RenderSettingBounds.clampAvatarLodFactor(9.0f), 1e-4f)
        assertEquals(1.75f, RenderSettingBounds.clampAvatarLodFactor(1.75f), 1e-4f)

        assertEquals(
            RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
            RenderSettingBounds.clampAvatarDrawDistance(0f),
            1e-4f,
        )
        assertEquals(16f, RenderSettingBounds.clampAvatarDrawDistance(4f), 1e-4f)
        assertEquals(512f, RenderSettingBounds.clampAvatarDrawDistance(999f), 1e-4f)
        assertEquals(64f, RenderSettingBounds.clampAvatarDrawDistance(64f), 1e-4f)

        assertEquals(
            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
            RenderSettingBounds.clampMaxAttachmentsPerAvatar(-5),
        )
        assertEquals(
            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED,
            RenderSettingBounds.clampMaxAttachmentsPerAvatar(0),
        )
        assertEquals(64, RenderSettingBounds.clampMaxAttachmentsPerAvatar(200))
        assertEquals(24, RenderSettingBounds.clampMaxAttachmentsPerAvatar(24))
    }

    @Test
    fun savedGraphicsPresetCodecIsBackwardCompatibleAndRoundTripsAvatarFields() {
        val legacyJson = """
            [{
              "name": "LegacyPreset",
              "drawDistanceMeters": 128.0,
              "maxDrawnObjects": 500,
              "lodFactor": 1.25,
              "pbrMaterialsEnabled": true
            }]
        """.trimIndent()
        val decodedLegacy = SavedGraphicsPresetCodec.decode(legacyJson)
        assertEquals(1, decodedLegacy.size)
        val legacySnap = decodedLegacy[0].snapshot
        assertEquals(RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD, legacySnap.avatarLodFactor, 1e-4f)
        assertEquals(AvatarPbrMaterialsMode.MATCH_WORLD, legacySnap.avatarPbrMaterialsMode)
        assertEquals(RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD, legacySnap.avatarDrawDistanceMeters, 1e-4f)
        assertEquals(RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO, legacySnap.maxAttachmentsPerAvatar)

        val customSnap = legacySnap.copy(
            avatarLodFactor = 2.5f,
            avatarPbrMaterialsMode = AvatarPbrMaterialsMode.BASE_COLOR_ONLY,
            avatarDrawDistanceMeters = 72f,
            maxAttachmentsPerAvatar = 18,
        )
        assertFalse(legacySnap.approxEquals(customSnap))
        val encoded = SavedGraphicsPresetCodec.encode(listOf(SavedGraphicsPreset("Custom", customSnap)))
        val decodedCustom = SavedGraphicsPresetCodec.decode(encoded)
        assertEquals(1, decodedCustom.size)
        assertTrue(customSnap.approxEquals(decodedCustom[0].snapshot))
        assertEquals(2.5f, decodedCustom[0].snapshot.avatarLodFactor, 1e-4f)
        assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, decodedCustom[0].snapshot.avatarPbrMaterialsMode)
        assertEquals(72f, decodedCustom[0].snapshot.avatarDrawDistanceMeters, 1e-4f)
        assertEquals(18, decodedCustom[0].snapshot.maxAttachmentsPerAvatar)
    }
}
