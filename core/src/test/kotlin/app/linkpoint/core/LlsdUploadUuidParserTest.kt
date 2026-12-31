package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class LlsdUploadUuidParserTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun parseLlsdUploadUuidDistinguishesValidAbsentAndInvalidOutcomes() {
        val validUuid = UUID.fromString("11111111-2222-4333-8444-555555555555")

        assertEquals(LlsdUploadUuidResult.Valid(validUuid), parseLlsdUploadUuid(validUuid))
        assertEquals(LlsdUploadUuidResult.Valid(validUuid), parseLlsdUploadUuid(validUuid.toString()))
        assertEquals(LlsdUploadUuidResult.Valid(validUuid), parseLlsdUploadUuid("  $validUuid \n"))
        assertEquals(validUuid, parseLlsdUploadUuid(validUuid.toString()).validOrNull())

        assertEquals(LlsdUploadUuidResult.Absent, parseLlsdUploadUuid(null))
        assertEquals(LlsdUploadUuidResult.Absent, parseLlsdUploadUuid(""))
        assertEquals(LlsdUploadUuidResult.Absent, parseLlsdUploadUuid("   \t "))
        assertNull(parseLlsdUploadUuid(null).validOrNull())

        assertEquals(LlsdUploadUuidResult.Invalid, parseLlsdUploadUuid(Messages.NULL_UUID))
        assertEquals(LlsdUploadUuidResult.Invalid, parseLlsdUploadUuid(Messages.NULL_UUID.toString()))
        assertEquals(LlsdUploadUuidResult.Invalid, parseLlsdUploadUuid("  ${Messages.NULL_UUID}  "))
        assertEquals(LlsdUploadUuidResult.Invalid, parseLlsdUploadUuid("not-a-uuid"))
        assertEquals(LlsdUploadUuidResult.Invalid, parseLlsdUploadUuid(42))
        assertNull(parseLlsdUploadUuid("not-a-uuid").validOrNull())
    }

    @Test
    fun parseLlsdUploadUuidHandlesDecodedLlsdXmlPayloads() {
        val validUuid = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")

        val uuidTagMap = Llsd.parseXml(
            "<llsd><map><key>new_asset</key><uuid>$validUuid</uuid></map></llsd>".toByteArray(),
        ).asLlsdMap().orEmpty()
        assertEquals(LlsdUploadUuidResult.Valid(validUuid), parseLlsdUploadUuid(uuidTagMap["new_asset"]))

        val stringTagMap = Llsd.parseXml(
            "<llsd><map><key>new_asset</key><string> $validUuid </string></map></llsd>".toByteArray(),
        ).asLlsdMap().orEmpty()
        assertEquals(LlsdUploadUuidResult.Valid(validUuid), parseLlsdUploadUuid(stringTagMap["new_asset"]))

        val stringNullMap = Llsd.parseXml(
            "<llsd><map><key>new_asset</key><string>${Messages.NULL_UUID}</string></map></llsd>".toByteArray(),
        ).asLlsdMap().orEmpty()
        assertEquals(LlsdUploadUuidResult.Invalid, parseLlsdUploadUuid(stringNullMap["new_asset"]))

        val emptyUuidTagMap = Llsd.parseXml(
            "<llsd><map><key>new_asset</key><uuid/></map></llsd>".toByteArray(),
        ).asLlsdMap().orEmpty()
        assertEquals(LlsdUploadUuidResult.Invalid, parseLlsdUploadUuid(emptyUuidTagMap["new_asset"]))

        val malformedStringMap = Llsd.parseXml(
            "<llsd><map><key>new_asset</key><string>invalid-asset-id</string></map></llsd>".toByteArray(),
        ).asLlsdMap().orEmpty()
        assertEquals(LlsdUploadUuidResult.Invalid, parseLlsdUploadUuid(malformedStringMap["new_asset"]))

        val undefMap = Llsd.parseXml(
            "<llsd><map><key>new_asset</key><undef/></map></llsd>".toByteArray(),
        ).asLlsdMap().orEmpty()
        assertEquals(LlsdUploadUuidResult.Absent, parseLlsdUploadUuid(undefMap["new_asset"]))

        val omittedMap = Llsd.parseXml(
            "<llsd><map><key>state</key><string>complete</string></map></llsd>".toByteArray(),
        ).asLlsdMap().orEmpty()
        assertEquals(LlsdUploadUuidResult.Absent, parseLlsdUploadUuid(omittedMap["new_asset"]))
    }

    @Test
    fun parseNonNilLlsdUuidAndParseReadableTextAssetIdPreserveSentinelPolicies() {
        val regularUuid = UUID.fromString("12345678-1234-4321-8234-123456789abc")

        // Regular UUIDs pass both helpers whether encoded as UUID or String.
        assertEquals(regularUuid, parseNonNilLlsdUuid(regularUuid))
        assertEquals(regularUuid, parseNonNilLlsdUuid(regularUuid.toString()))
        assertEquals(regularUuid, parseReadableTextAssetId(regularUuid))
        assertEquals(regularUuid, parseReadableTextAssetId(" $regularUuid "))

        // Blank and invisible textures remain valid for texture/bake uploads via parseNonNilLlsdUuid,
        // while parseReadableTextAssetId masks them for notecard/script/inventory-item uploads.
        assertEquals(FaceAppearance.BLANK_ID, parseNonNilLlsdUuid(FaceAppearance.BLANK_ID))
        assertEquals(FaceAppearance.BLANK_ID, parseNonNilLlsdUuid(FaceAppearance.BLANK_ID.toString()))
        assertNull(parseReadableTextAssetId(FaceAppearance.BLANK_ID))
        assertNull(parseReadableTextAssetId(FaceAppearance.BLANK_ID.toString()))

        assertEquals(AvatarTextureSlots.IMG_INVISIBLE, parseNonNilLlsdUuid(AvatarTextureSlots.IMG_INVISIBLE))
        assertEquals(AvatarTextureSlots.IMG_INVISIBLE, parseNonNilLlsdUuid(AvatarTextureSlots.IMG_INVISIBLE.toString()))
        assertNull(parseReadableTextAssetId(AvatarTextureSlots.IMG_INVISIBLE))
        assertNull(parseReadableTextAssetId(AvatarTextureSlots.IMG_INVISIBLE.toString()))

        // BoM and default-avatar sentinels are masked by parseReadableTextAssetId.
        assertNull(parseReadableTextAssetId(AvatarTextureSlots.BOM_HEAD))
        assertNull(parseReadableTextAssetId(AvatarTextureSlots.BOM_HEAD.toString()))
        assertNull(parseReadableTextAssetId(AvatarTextureSlots.IMG_DEFAULT_AVATAR))

        // Nil and malformed values return null from both helpers.
        assertNull(parseNonNilLlsdUuid(Messages.NULL_UUID))
        assertNull(parseNonNilLlsdUuid(Messages.NULL_UUID.toString()))
        assertNull(parseNonNilLlsdUuid("not-a-uuid"))
        assertNull(parseReadableTextAssetId(Messages.NULL_UUID))
        assertNull(parseReadableTextAssetId(Messages.NULL_UUID.toString()))
        assertNull(parseReadableTextAssetId("not-a-uuid"))
    }
}
