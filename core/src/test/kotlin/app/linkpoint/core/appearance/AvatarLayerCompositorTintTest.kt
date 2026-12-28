package app.linkpoint.core.appearance

import app.linkpoint.core.model.WearableType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarLayerCompositorTintTest {
    @Test
    fun isWearableTintParamMatchesAllSupportedWearableRgbIds() {
        val expectedByType = mapOf(
            WearableType.SHIRT to listOf(803, 804, 805),
            WearableType.PANTS to listOf(806, 807, 808),
            WearableType.SHOES to listOf(812, 813, 817),
            WearableType.SOCKS to listOf(818, 819, 820),
            WearableType.JACKET to listOf(834, 835, 836),
            WearableType.GLOVES to listOf(827, 829, 830),
            WearableType.UNDERSHIRT to listOf(821, 822, 823),
            WearableType.UNDERPANTS to listOf(824, 825, 826),
            WearableType.SKIRT to listOf(921, 922, 923),
            WearableType.TATTOO to listOf(1071, 1072, 1073),
            WearableType.UNIVERSAL to listOf(1200, 1201, 1202),
        )

        for ((type, ids) in expectedByType) {
            for (id in ids) {
                assertTrue("Expected param $id to be a tint param for $type", AvatarLayerCompositor.isWearableTintParam(type, id))
            }
            val (r, g, b) = AvatarLayerCompositor.extractWearableTint(
                wearableType = type,
                parameters = mapOf(ids[0] to 0.25f, ids[1] to 0.5f, ids[2] to 0.75f),
            )
            assertEquals(0.25f, r, 1e-4f)
            assertEquals(0.5f, g, 1e-4f)
            assertEquals(0.75f, b, 1e-4f)
        }
    }

    @Test
    fun isWearableTintParamRejectsNonTintAndCrossTypeParams() {
        // Fit slider on shirt is not a tint parameter.
        assertFalse(AvatarLayerCompositor.isWearableTintParam(WearableType.SHIRT, 800))
        // Shirt tint parameter does not match pants.
        assertFalse(AvatarLayerCompositor.isWearableTintParam(WearableType.PANTS, 803))
        // Non-tintable wearable types always return false.
        assertFalse(AvatarLayerCompositor.isWearableTintParam(WearableType.SHAPE, 33))
        assertFalse(AvatarLayerCompositor.isWearableTintParam(WearableType.SKIN, 803))
        assertFalse(AvatarLayerCompositor.isWearableTintParam(WearableType.HAIR, 803))
        assertFalse(AvatarLayerCompositor.isWearableTintParam(WearableType.EYES, 803))
        assertFalse(AvatarLayerCompositor.isWearableTintParam(WearableType.ALPHA, 803))
        assertFalse(AvatarLayerCompositor.isWearableTintParam(WearableType.PHYSICS, 10000))
    }
}
