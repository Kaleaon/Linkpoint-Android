package app.linkpoint.core

import app.linkpoint.core.scene.AvatarTextureSlots
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class BomSentinelUuidTest {
    @Test
    fun bomSentinelsMatchOfficialImgUseBakedTable() {
        val expected = mapOf(
            AvatarTextureSlots.BOM_HEAD to "5a9f4a74-30f2-821c-b88d-70499d3e7183",
            AvatarTextureSlots.BOM_UPPER to "ae2de45c-d252-50b8-5c6e-19f39ce79317",
            AvatarTextureSlots.BOM_LOWER to "24daea5f-0539-cfcf-047f-fbc40b2786ba",
            AvatarTextureSlots.BOM_EYES to "52cc6bb6-2ee5-e632-d3ad-50197b1dcb8a",
            AvatarTextureSlots.BOM_SKIRT to "43529ce8-7faa-ad92-165a-bc4078371687",
            AvatarTextureSlots.BOM_HAIR to "09aac1fb-6bce-0bee-7d44-caac6dbb6c63",
            AvatarTextureSlots.BOM_LEFTARM to "ff62763f-d60a-9855-890b-0c96f8f8cd98",
            AvatarTextureSlots.BOM_LEFTLEG to "8e915e25-31d1-cc95-ae08-d58a47488251",
            AvatarTextureSlots.BOM_AUX1 to "9742065b-19b5-297c-858a-29711d539043",
            AvatarTextureSlots.BOM_AUX2 to "03642e83-2bd1-4eb9-34b4-4c47ed586d2d",
            AvatarTextureSlots.BOM_AUX3 to "edd51b77-fc10-ce7a-4b3d-011dfc349e4f",
        )
        assertEquals(11, expected.size)
        for ((actual, uuid) in expected) assertEquals(UUID.fromString(uuid), actual)
    }
}
