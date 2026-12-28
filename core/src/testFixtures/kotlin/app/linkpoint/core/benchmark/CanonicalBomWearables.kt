package app.linkpoint.core.benchmark

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import java.util.UUID

/**
 * Shared canonical BoM wearable layer builder matching `tools/ci/canonical_workloads.json`,
 * `mockgrid/src/main/kotlin/OarBuilderMain.kt`, and `BenchmarkWorkloadServer.buildBomWearables`.
 */
object CanonicalBomWearables {
    val CANONICAL_WEARABLE_TYPES: List<WearableType> = listOf(
        WearableType.SKIN,
        WearableType.SHIRT,
        WearableType.PANTS,
        WearableType.TATTOO,
    )

    fun buildForTier(
        tier: CanonicalWorkloadTier,
        ownerId: UUID,
        textures: List<UUID>,
        namePrefix: String = "Live BoM",
        nameSuffix: String = "",
    ): List<Pair<WearableType, LLWearable>> {
        val count = tier.bomWearableCount
        if (count <= 0) return emptyList()
        require(textures.size >= count) {
            "Expected at least $count distinct textures for tier '${tier.id}', got ${textures.size}"
        }
        val suffix = if (nameSuffix.isNotEmpty()) " $nameSuffix" else ""
        val allLayers = listOf(
            WearableType.SKIN to LLWearable.createDefault(
                wearableType = WearableType.SKIN,
                name = "$namePrefix Skin$suffix",
                ownerId = ownerId,
            ).withTexture(AvatarTextureSlots.HEAD_BODYPAINT, textures[0])
                .withTexture(AvatarTextureSlots.UPPER_BODYPAINT, textures[0])
                .withTexture(AvatarTextureSlots.LOWER_BODYPAINT, textures[0]),
            WearableType.SHIRT to LLWearable.createDefault(
                wearableType = WearableType.SHIRT,
                name = "$namePrefix Shirt$suffix",
                ownerId = ownerId,
            ).withTexture(AvatarTextureSlots.UPPER_SHIRT, textures[1 % textures.size]),
            WearableType.PANTS to LLWearable.createDefault(
                wearableType = WearableType.PANTS,
                name = "$namePrefix Pants$suffix",
                ownerId = ownerId,
            ).withTexture(AvatarTextureSlots.LOWER_PANTS, textures[2 % textures.size]),
            WearableType.TATTOO to LLWearable.createDefault(
                wearableType = WearableType.TATTOO,
                name = "$namePrefix Tattoo$suffix",
                ownerId = ownerId,
            ).withTexture(AvatarTextureSlots.HEAD_TATTOO, textures[3 % textures.size])
                .withTexture(AvatarTextureSlots.UPPER_TATTOO, textures[3 % textures.size])
                .withTexture(AvatarTextureSlots.LOWER_TATTOO, textures[3 % textures.size]),
        )
        return allLayers.take(count)
    }
}
