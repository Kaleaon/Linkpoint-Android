package app.linkpoint.core

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.LLWearableAsset
import app.linkpoint.core.scene.LLWearableCodec
import app.linkpoint.core.scene.LLWearablePermissions
import app.linkpoint.core.scene.LLWearableSaleInfo
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LLWearableAndVisualParamsTest {
    @Test
    fun roundTripPreservesUneditedParametersPermissionsSaleInfoAndTextures() {
        val creatorId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001")
        val ownerId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000002")
        val lastOwnerId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000003")
        val groupId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000004")
        val texId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000009")

        val rawText =
            """
            LLWearable version 22
            Classic Female Shape
            Custom baseline shape
            	permissions 0
            	{
            		base_mask	7fffffff
            		owner_mask	0008e000
            		group_mask	00002000
            		everyone_mask	00000000
            		next_owner_mask	00082000
            		creator_id	$creatorId
            		owner_id	$ownerId
            		last_owner_id	$lastOwnerId
            		group_id	$groupId
            	}
            	sale_info	0
            	{
            		sale_type	copy
            		sale_price	25
            	}
            type 0
            parameters 4
            33 0.625
            682 -.25
            9999 0.42
            12345 -0.75
            textures 1
            0 $texId
            """.trimIndent()

        val parsed = LLWearableCodec.parse(rawText)
        assertEquals(22, parsed.version)
        assertEquals("Classic Female Shape", parsed.name)
        assertEquals("Custom baseline shape", parsed.description)
        assertEquals(WearableType.SHAPE, parsed.wearableType)
        assertEquals(0x7FFFFFFFL, parsed.permissions.baseMask)
        assertEquals(0x0008E000L, parsed.permissions.ownerMask)
        assertEquals(0x00002000L, parsed.permissions.groupMask)
        assertEquals(0x00082000L, parsed.permissions.nextOwnerMask)
        assertEquals(creatorId, parsed.permissions.creatorId)
        assertEquals(ownerId, parsed.permissions.ownerId)
        assertEquals(lastOwnerId, parsed.permissions.lastOwnerId)
        assertEquals(groupId, parsed.permissions.groupId)
        assertTrue(parsed.permissions.isModifiable)
        assertEquals("copy", parsed.saleInfo.saleType)
        assertEquals(25, parsed.saleInfo.salePrice)
        assertEquals(0.625f, parsed.parameters[33]!!, 0.001f)
        assertEquals(-0.25f, parsed.parameters[682]!!, 0.001f)
        assertEquals(0.42f, parsed.parameters[9999]!!, 0.001f)
        assertEquals(-0.75f, parsed.parameters[12345]!!, 0.001f)
        assertEquals(texId, parsed.textures[0])

        // Edit only Height (paramId 33) and Egg Head (paramId 646) via VisualParams byte array.
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val eggHeadSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_EGG_HEAD }
        var vp = LLWearableCodec.extractVisualParams(parsed)
        vp = VisualParams.writeSlider(vp, heightSpec, 0.80f)
        vp = VisualParams.writeSlider(vp, eggHeadSpec, 0.25f)

        val updated = LLWearableCodec.applyVisualParams(parsed, vp)
        val encodedBytes = LLWearableCodec.serialize(updated)
        val reparsed = LLWearableCodec.parse(encodedBytes)

        // Header and metadata preserved
        assertTrue(encodedBytes.toString(Charsets.UTF_8).startsWith("LLWearable version 22\n"))
        assertEquals(parsed.name, reparsed.name)
        assertEquals(parsed.description, reparsed.description)
        assertEquals(parsed.permissions, reparsed.permissions)
        assertEquals(parsed.saleInfo, reparsed.saleInfo)
        assertEquals(parsed.textures, reparsed.textures)

        // Edited sliders updated accurately using official avatar_lad.xml min/max ranges
        assertEquals(VisualParams.normalizedToWearableFloat(heightSpec, 0.80f), reparsed.parameters[33]!!, 0.02f)
        assertEquals(VisualParams.normalizedToWearableFloat(eggHeadSpec, 0.25f), reparsed.parameters[646]!!, 0.02f)

        // Unedited unknown parameters preserved untouched
        assertEquals(0.42f, reparsed.parameters[9999]!!, 0.0001f)
        assertEquals(-0.75f, reparsed.parameters[12345]!!, 0.0001f)
    }

    @Test
    fun serializerSupportsNonShapeWearableTypesAndNoModifyPermissions() {
        val asset =
            LLWearableAsset(
                name = "Cyber Jacket",
                description = "Read-only wearable",
                wearableType = WearableType.JACKET,
                permissions =
                LLWearablePermissions(
                    baseMask = LLWearablePermissions.PERM_COPY or LLWearablePermissions.PERM_TRANSFER,
                    ownerMask = LLWearablePermissions.PERM_COPY,
                ),
                saleInfo = LLWearableSaleInfo(saleType = "not", salePrice = 0),
                parameters = mapOf(800 to 0.75f),
                textures = mapOf(5 to UUID.fromString("11111111-1111-4111-8111-111111111111")),
            )
        assertFalse(asset.permissions.isModifiable)

        val roundTripped = LLWearableCodec.parse(LLWearableCodec.serialize(asset))
        assertEquals(WearableType.JACKET, roundTripped.wearableType)
        assertFalse(roundTripped.permissions.isModifiable)
        assertEquals(0.75f, roundTripped.parameters[800]!!, 0.001f)
        assertEquals(asset.textures, roundTripped.textures)
    }

    @Test
    fun allExpandedVisualParamsMapWithinStandardRangeAndRoundTripCleanly() {
        val expectedCategories =
            listOf(
                "Body",
                "Torso",
                "Legs",
                "Head",
                "Eyes",
                "Ears",
                "Nose",
                "Mouth",
                "Chin",
            )
        assertEquals(expectedCategories, VisualParams.SLIDER_CATEGORIES)

        val sliders = VisualParams.EDITABLE_SLIDERS
        assertTrue("Expected expanded slider catalog beyond 17 body sliders", sliders.size >= 80)

        // Every category must have at least one slider
        for (cat in expectedCategories) {
            val inCat = VisualParams.slidersForCategory(cat)
            assertTrue("Category $cat should have at least one slider", inCat.isNotEmpty())
        }

        // Unique IDs and unique paramIndex strictly within 0 until STANDARD_PARAM_COUNT
        assertEquals(sliders.size, sliders.map { it.id }.toSet().size)
        assertEquals(sliders.size, sliders.map { it.paramIndex }.toSet().size)
        for (spec in sliders) {
            assertTrue(
                "Slider ${spec.label} paramIndex ${spec.paramIndex} must be in 0 until ${VisualParams.STANDARD_PARAM_COUNT}",
                spec.paramIndex in 0 until VisualParams.STANDARD_PARAM_COUNT,
            )
            assertTrue(
                "Slider ${spec.label} valueMax must exceed valueMin",
                spec.valueMax > spec.valueMin,
            )
        }

        // Round-trip every slider through writeSlider / readSlider and wearable float conversion
        var params = VisualParams.defaultParams()
        for ((index, spec) in sliders.withIndex()) {
            val target = ((index * 17) % 100) / 100f
            params = VisualParams.writeSlider(params, spec, target)
            val readBack = VisualParams.readSlider(params, spec)
            assertEquals("Round-trip mismatch for ${spec.label}", target, readBack, 0.01f)

            val wearableFloat = VisualParams.normalizedToWearableFloat(spec, readBack)
            val normBack = VisualParams.wearableFloatToNormalized(spec, wearableFloat)
            assertEquals("Wearable float mismatch for ${spec.label}", readBack, normBack, 0.005f)
        }
    }

    @Test
    fun sexFilteringAndHoverHeightPreviewHelpersBehaveConsistently() {
        val femaleParams = VisualParams.defaultParams().also { it[VisualParams.IDX_MALE] = 0 }
        val maleParams = VisualParams.defaultParams().also { it[VisualParams.IDX_MALE] = 255.toByte() }
        assertFalse(VisualParams.isMaleAvatar(femaleParams))
        assertTrue(VisualParams.isMaleAvatar(maleParams))

        val femaleSliders = VisualParams.filterSlidersForParams(VisualParams.EDITABLE_SLIDERS, femaleParams)
        val maleSliders = VisualParams.filterSlidersForParams(VisualParams.EDITABLE_SLIDERS, maleParams)
        val femaleIds = femaleSliders.map { it.id }.toSet()
        val maleIds = maleSliders.map { it.id }.toSet()

        // Female-only sliders (e.g. Breast Size 105, Breast Buoyancy 507) appear only for female.
        assertTrue(105 in femaleIds)
        assertFalse(105 in maleIds)
        // Male-only sliders (e.g. Pectorals 678) appear only for male.
        assertTrue(678 in maleIds)
        assertFalse(678 in femaleIds)
        // Unisex sliders (Height 33, Hover 11001) appear for both.
        assertTrue(33 in femaleIds && 33 in maleIds)
        assertTrue(VisualParams.PARAM_ID_HOVER in femaleIds && VisualParams.PARAM_ID_HOVER in maleIds)

        val hoverSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_HOVER }
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val neutralHover = VisualParams.hoverHeightZ(VisualParams.defaultParams())
        assertEquals(0f, neutralHover, 0.02f)

        val raisedParams = VisualParams.writeSlider(VisualParams.defaultParams(), hoverSpec, 0.75f)
        val raisedHover = VisualParams.hoverHeightZ(raisedParams)
        assertTrue("Expected positive hover Z for 0.75 normalized, got $raisedHover", raisedHover > 0.5f)

        // Dragging an unrelated slider preserves existing hover height.
        val previousHover = app.linkpoint.core.scene.Vec3(0f, 0f, 0.35f)
        assertEquals(
            previousHover,
            VisualParams.resolvePreviewHoverHeight(heightSpec, raisedParams, previousHover),
        )
        // Dragging the Hover slider updates hover height Z.
        assertEquals(
            raisedHover,
            VisualParams.resolvePreviewHoverHeight(hoverSpec, raisedParams, previousHover).z,
            0.001f,
        )
        // Reset/revert (editedSpec == null) refreshes hover height Z from params.
        assertEquals(
            raisedHover,
            VisualParams.resolvePreviewHoverHeight(null, raisedParams, previousHover).z,
            0.001f,
        )
    }

    @Test
    fun llWearableApplyToVisualParamsNormalizesAlignedBoundsAndPreservesNonWireSliders() {
        val skinColorSpec = VisualParams.sliderFor(WearableType.SKIN, 110)!!
        val lipglossSpec = VisualParams.sliderFor(WearableType.SKIN, 118)!!
        assertEquals(37, skinColorSpec.paramIndex)
        assertEquals(-1, lipglossSpec.paramIndex)
        assertEquals(0.1f, skinColorSpec.valueMax, 1e-6f)
        assertEquals(skinColorSpec.valueMax, skinColorSpec.maxValue, 1e-6f)

        val skin = app.linkpoint.core.scene.LLWearable.createDefault(WearableType.SKIN, "Tone Skin")
            .withSliderNormalized(skinColorSpec, 0.5f)
            .withSliderNormalized(lipglossSpec, 0.75f)
        assertEquals(0.05f, skin.parameters[110]!!, 1e-5f)
        assertEquals(0.75f, skin.parameters[118]!!, 1e-5f)
        assertEquals(0.5f, skin.readSliderNormalized(skinColorSpec), 1e-4f)
        assertEquals(0.75f, skin.readSliderNormalized(lipglossSpec), 1e-4f)

        val base = VisualParams.defaultParams()
        val applied = skin.applyToVisualParams(base)
        assertEquals((0.5f * 255f).toInt(), applied[skinColorSpec.paramIndex].toInt() and 0xFF)
        assertEquals(base[VisualParams.IDX_HEIGHT], applied[VisualParams.IDX_HEIGHT])
        assertEquals(base[VisualParams.IDX_HAND_SIZE], applied[VisualParams.IDX_HAND_SIZE])
        assertEquals(base[VisualParams.IDX_LOVE_HANDLES], applied[VisualParams.IDX_LOVE_HANDLES])

        // Non-wire slider must be a safe no-op in writeSlider while remaining serializable in LLWearable.
        val afterNonWire = VisualParams.writeSlider(applied, lipglossSpec, 1.0f)
        assertTrue(applied.contentEquals(afterNonWire))
    }
}
