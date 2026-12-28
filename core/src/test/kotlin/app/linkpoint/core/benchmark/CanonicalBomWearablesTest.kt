package app.linkpoint.core.benchmark

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class CanonicalBomWearablesTest {
    @Test
    fun crowdedAvatarsBuildsAllFourCanonicalBomLayersWithDistinctTextureSlots() {
        val tier = CanonicalWorkloads.tierById(CanonicalWorkloads.CROWDED_AVATARS_ID)
        assertEquals(4, tier.bomWearableCount)

        val ownerId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val textures = List(tier.bomWearableCount) { idx ->
            UUID.nameUUIDFromBytes("canonical-bom-tex-$idx".toByteArray(Charsets.UTF_8))
        }
        val built = CanonicalBomWearables.buildForTier(
            tier = tier,
            ownerId = ownerId,
            textures = textures,
            nameSuffix = "0",
        )

        assertEquals(tier.bomWearableCount, built.size)
        assertEquals(
            listOf(WearableType.SKIN, WearableType.SHIRT, WearableType.PANTS, WearableType.TATTOO),
            built.map { it.first },
        )

        val byType = built.toMap()
        val skin = byType.getValue(WearableType.SKIN)
        assertEquals(textures[0], skin.textures[AvatarTextureSlots.HEAD_BODYPAINT])
        assertEquals(textures[0], skin.textures[AvatarTextureSlots.UPPER_BODYPAINT])
        assertEquals(textures[0], skin.textures[AvatarTextureSlots.LOWER_BODYPAINT])

        val shirt = byType.getValue(WearableType.SHIRT)
        assertEquals(textures[1], shirt.textures[AvatarTextureSlots.UPPER_SHIRT])

        val pants = byType.getValue(WearableType.PANTS)
        assertEquals(textures[2], pants.textures[AvatarTextureSlots.LOWER_PANTS])

        val tattoo = byType.getValue(WearableType.TATTOO)
        assertEquals(textures[3], tattoo.textures[AvatarTextureSlots.HEAD_TATTOO])
        assertEquals(textures[3], tattoo.textures[AvatarTextureSlots.UPPER_TATTOO])
        assertEquals(textures[3], tattoo.textures[AvatarTextureSlots.LOWER_TATTOO])

        var appliedParams = ByteArray(VisualParams.STANDARD_PARAM_COUNT) { 128.toByte() }
        for ((wearableType, wearable) in built) {
            val roundTripped = LLWearable.parse(wearable.serializeBytes())
            assertEquals("Wearable type must survive round-trip", wearableType, roundTripped.wearableType)
            assertEquals("Wearable textures must survive round-trip", wearable.textures, roundTripped.textures)
            appliedParams = roundTripped.applyToVisualParams(appliedParams)
        }
        assertEquals(VisualParams.STANDARD_PARAM_COUNT, appliedParams.size)
    }

    @Test
    fun nonBomCanonicalTiersBuildZeroWearables() {
        val ownerId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val nonBomTierIds = listOf(
            CanonicalWorkloads.SPARSE_BASELINE_ID,
            CanonicalWorkloads.DENSE_PBR_ID,
            CanonicalWorkloads.TELEPORT_CHURN_ID,
        )
        for (tierId in nonBomTierIds) {
            val tier = CanonicalWorkloads.tierById(tierId)
            assertEquals("Expected 0 BoM wearables for $tierId", 0, tier.bomWearableCount)
            val built = CanonicalBomWearables.buildForTier(
                tier = tier,
                ownerId = ownerId,
                textures = emptyList(),
            )
            assertTrue("Expected empty wearable list for $tierId", built.isEmpty())
        }
    }
}
