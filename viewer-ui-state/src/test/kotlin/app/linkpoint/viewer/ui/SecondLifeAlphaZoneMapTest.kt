package app.linkpoint.viewer.ui

import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.core.scene.WearableSaleInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SecondLifeAlphaZoneMapTest {

    @Test
    fun allAnatomicalZonesHaveValidClosedUvPolygonsInNormalizedRange() {
        for (zone in AlphaBodyZone.entries) {
            val polygons = SecondLifeAlphaZoneMap.uvPolygonsFor(zone)
            assertTrue("Expected UV polygons for $zone", polygons.isNotEmpty())
            for (poly in polygons) {
                assertTrue("Polygon for $zone must have >= 3 vertices", poly.points.size >= 3)
                for (pt in poly.points) {
                    assertTrue("u=${pt.u} out of [0,1] for $zone", pt.u in 0f..1f)
                    assertTrue("v=${pt.v} out of [0,1] for $zone", pt.v in 0f..1f)
                }
            }
        }
    }

    @Test
    fun uvPolygonHitTestingMatchesExpectedZonesAcrossHeadUpperAndLower() {
        assertEquals(AlphaBodyZone.HEAD, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.HEAD, 0.50f, 0.50f))
        assertNull(SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.HEAD, 0.01f, 0.01f))

        assertEquals(AlphaBodyZone.NECK, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.UPPER, 0.26f, 0.50f))
        assertEquals(AlphaBodyZone.SHOULDER_L, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.UPPER, 0.10f, 0.50f))
        assertEquals(AlphaBodyZone.SHOULDER_R, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.UPPER, 0.40f, 0.50f))
        assertEquals(AlphaBodyZone.CHEST, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.UPPER, 0.26f, 0.67f))
        assertEquals(AlphaBodyZone.ABDOMEN, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.UPPER, 0.26f, 0.86f))
        assertEquals(AlphaBodyZone.BACK, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.UPPER, 0.74f, 0.67f))
        assertEquals(AlphaBodyZone.UPPER_ARM_L, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.UPPER, 0.16f, 0.20f))
        assertTrue(
            "UPPER_ARM_R shares canonical SL arm UV island",
            SecondLifeAlphaZoneMap.uvPolygonsFor(AlphaBodyZone.UPPER_ARM_R).any { it.contains(0.16f, 0.20f) },
        )
        assertEquals(AlphaBodyZone.FOREARM_L, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.UPPER, 0.42f, 0.20f))
        assertTrue(
            "FOREARM_R shares canonical SL forearm UV island",
            SecondLifeAlphaZoneMap.uvPolygonsFor(AlphaBodyZone.FOREARM_R).any { it.contains(0.42f, 0.20f) },
        )
        assertEquals(AlphaBodyZone.HAND_L, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.UPPER, 0.80f, 0.20f))
        assertTrue(
            "HAND_R shares canonical SL hand UV island",
            SecondLifeAlphaZoneMap.uvPolygonsFor(AlphaBodyZone.HAND_R).any { it.contains(0.80f, 0.20f) },
        )

        assertEquals(AlphaBodyZone.PELVIS, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.LOWER, 0.26f, 0.16f))
        assertEquals(AlphaBodyZone.THIGH_L, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.LOWER, 0.15f, 0.38f))
        assertEquals(AlphaBodyZone.CALF_R, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.LOWER, 0.36f, 0.66f))
        assertEquals(AlphaBodyZone.FOOT_L, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.LOWER, 0.26f, 0.88f))
        assertEquals(AlphaBodyZone.FOOT_R, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.LOWER, 0.74f, 0.88f))
        assertEquals(AlphaBodyZone.FOOT_L, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.LOWER, 0.20f, 0.99f))
        assertEquals(AlphaBodyZone.FOOT_R, SecondLifeAlphaZoneMap.hitTestUv(AlphaMaskChannel.LOWER, 0.75f, 0.99f))
    }

    @Test
    fun silhouetteHitTestingWorksForFrontAndBackViews() {
        // Front chest center (130/260 = 0.5, 120/460 ~= 0.26)
        assertEquals(AlphaBodyZone.CHEST, SecondLifeAlphaZoneMap.hitTestBodyMap(AlphaBodyView.FRONT, 130f / 260f, 120f / 460f))
        // Back torso center maps to BACK
        assertEquals(AlphaBodyZone.BACK, SecondLifeAlphaZoneMap.hitTestBodyMap(AlphaBodyView.BACK, 130f / 260f, 150f / 460f))
        // Left upper arm on Front (78/260, 145/460) vs Right upper arm on Back at same screen coords
        assertEquals(AlphaBodyZone.UPPER_ARM_L, SecondLifeAlphaZoneMap.hitTestBodyMap(AlphaBodyView.FRONT, 78f / 260f, 145f / 460f))
        assertEquals(AlphaBodyZone.UPPER_ARM_R, SecondLifeAlphaZoneMap.hitTestBodyMap(AlphaBodyView.BACK, 78f / 260f, 145f / 460f))
        // Outside silhouette returns null
        assertNull(SecondLifeAlphaZoneMap.hitTestBodyMap(AlphaBodyView.FRONT, 0.02f, 0.02f))
    }

    @Test
    fun mirrorSymmetryAndUndoRedoWorkCorrectly() {
        val initial = AlphaBodyMapState(mirrorLR = true)
        val afterTapArm = initial.toggleZone(AlphaBodyZone.UPPER_ARM_L)
        assertTrue(AlphaBodyZone.UPPER_ARM_L in afterTapArm.hiddenZones)
        assertTrue(AlphaBodyZone.UPPER_ARM_R in afterTapArm.hiddenZones)
        assertTrue(afterTapArm.canUndo)
        assertFalse(afterTapArm.canRedo)

        // Disable mirror and unhide only right arm
        val unmirrored = afterTapArm.withMirrorLR(false).toggleZone(AlphaBodyZone.UPPER_ARM_R)
        assertTrue(AlphaBodyZone.UPPER_ARM_L in unmirrored.hiddenZones)
        assertFalse(AlphaBodyZone.UPPER_ARM_R in unmirrored.hiddenZones)

        // Undo restores both arms hidden
        val undone = unmirrored.undo()
        assertEquals(setOf(AlphaBodyZone.UPPER_ARM_L, AlphaBodyZone.UPPER_ARM_R), undone.hiddenZones)
        assertTrue(undone.canRedo)

        // Redo reapplies right arm unhidden
        val redone = undone.redo()
        assertEquals(setOf(AlphaBodyZone.UPPER_ARM_L), redone.hiddenZones)
    }

    @Test
    fun quickPresetsAndMinimalChannelSelectionMatchExpectedChannels() {
        val feetState = AlphaBodyMapState().applyPreset(AlphaQuickPreset.HIDE_FEET)
        assertEquals(setOf(AlphaBodyZone.FOOT_L, AlphaBodyZone.FOOT_R), feetState.hiddenZones)
        assertEquals(setOf(AlphaMaskChannel.LOWER), feetState.modifiedChannels())
        assertEquals(AlphaQuickPreset.HIDE_FEET, feetState.activePresetOrNull())

        val armsState = feetState.applyPreset(AlphaQuickPreset.HIDE_ARMS)
        assertEquals(setOf(AlphaMaskChannel.UPPER), armsState.modifiedChannels())

        val legsState = armsState.applyPreset(AlphaQuickPreset.HIDE_LEGS)
        assertEquals(setOf(AlphaMaskChannel.LOWER), legsState.modifiedChannels())

        val torsoState = legsState.applyPreset(AlphaQuickPreset.HIDE_TORSO)
        assertEquals(setOf(AlphaMaskChannel.UPPER, AlphaMaskChannel.LOWER), torsoState.modifiedChannels())

        // Full-channel toggles for EYES_ALPHA and HAIR_ALPHA
        val withEyesAndHair = torsoState
            .toggleFullChannel(AlphaMaskChannel.EYES)
            .toggleFullChannel(AlphaMaskChannel.HAIR)
        assertTrue(AlphaMaskChannel.EYES in withEyesAndHair.modifiedChannels())
        assertTrue(AlphaMaskChannel.HAIR in withEyesAndHair.modifiedChannels())

        val cleared = withEyesAndHair.applyPreset(AlphaQuickPreset.CLEAR_ALL)
        assertTrue(cleared.hiddenZones.isEmpty())
        assertTrue(cleared.hiddenFullChannels.isEmpty())
        assertTrue(cleared.modifiedChannels().isEmpty())
    }

    @Test
    fun rasterizerPolarityHasOpaqueWhiteVisibleSkinAndTransparentBlackHiddenSkin() {
        val size = 64
        val rgba = AlphaMaskRasterizer.rasterizeChannelToRgbaTopDown(
            channel = AlphaMaskChannel.LOWER,
            hiddenZones = setOf(AlphaBodyZone.FOOT_L),
            size = size,
            featherPx = 0,
        )
        assertEquals(size * size * 4, rgba.size)

        // Pixel inside FOOT_L UV (u=0.26, v=0.88) -> transparent black (0, 0, 0, 0)
        val hiddenX = (0.26f * size).toInt()
        val hiddenY = (0.88f * size).toInt()
        val hiddenIdx = (hiddenY * size + hiddenX) * 4
        assertEquals(0, rgba[hiddenIdx].toInt() and 0xFF)
        assertEquals(0, rgba[hiddenIdx + 1].toInt() and 0xFF)
        assertEquals(0, rgba[hiddenIdx + 2].toInt() and 0xFF)
        assertEquals(0, rgba[hiddenIdx + 3].toInt() and 0xFF)

        // Pixel inside unhidden PELVIS UV (u=0.26, v=0.16) -> opaque white (255, 255, 255, 255)
        val visX = (0.26f * size).toInt()
        val visY = (0.16f * size).toInt()
        val visIdx = (visY * size + visX) * 4
        assertEquals(255, rgba[visIdx].toInt() and 0xFF)
        assertEquals(255, rgba[visIdx + 1].toInt() and 0xFF)
        assertEquals(255, rgba[visIdx + 2].toInt() and 0xFF)
        assertEquals(255, rgba[visIdx + 3].toInt() and 0xFF)

        // Feathering creates intermediate alpha along the boundary
        val feathered = AlphaMaskRasterizer.rasterizeChannelToRgbaTopDown(
            channel = AlphaMaskChannel.LOWER,
            hiddenZones = setOf(AlphaBodyZone.FOOT_L),
            size = size,
            featherPx = 2,
        )
        var hasIntermediateAlpha = false
        var i = 3
        while (i < feathered.size) {
            val a = feathered[i].toInt() and 0xFF
            if (a in 1..254) {
                hasIntermediateAlpha = true
                break
            }
            i += 4
        }
        assertTrue("Expected soft feathered boundary pixels", hasIntermediateAlpha)
    }

    @Test
    fun encodeModifiedMasksAndBuildV22AlphaWearableOnlyPopulatesModifiedSlots() {
        val state = AlphaBodyMapState().applyPreset(AlphaQuickPreset.HIDE_FEET)
        val encoded = AlphaMaskRasterizer.encodeModifiedMasksToJ2k(state, size = 64)
        assertEquals(setOf(AlphaMaskChannel.LOWER), encoded.keys)
        val lowerBytes = encoded[AlphaMaskChannel.LOWER]
        assertNotNull(lowerBytes)
        assertTrue("Encoded J2K codestream must be non-empty", lowerBytes!!.size > 16)

        val uploadedLowerUuid = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val ownerId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val wearable = AlphaMaskRasterizer.buildAlphaWearable(
            name = "Boots Feet Alpha",
            uploadedTextureIdsByTeIndex = mapOf(AvatarTextureSlots.LOWER_ALPHA to uploadedLowerUuid),
            ownerId = ownerId,
        )

        assertEquals(LLWearable.FORMAT_VERSION, wearable.version)
        assertEquals(WearableType.ALPHA, wearable.wearableType)
        assertEquals(mapOf(AvatarTextureSlots.LOWER_ALPHA to uploadedLowerUuid), wearable.textures)
        assertNull(wearable.textures[AvatarTextureSlots.UPPER_ALPHA])
        assertNull(wearable.textures[AvatarTextureSlots.HEAD_ALPHA])
        assertNull(wearable.textures[AvatarTextureSlots.EYES_ALPHA])
        assertNull(wearable.textures[AvatarTextureSlots.HAIR_ALPHA])

        // Round-trip v22 serialization & parse
        val serialized = wearable.serialize()
        val parsed = LLWearable.parse(serialized)
        assertEquals(LLWearable.FORMAT_VERSION, parsed.version)
        assertEquals(WearableType.ALPHA, parsed.wearableType)
        assertEquals("Boots Feet Alpha", parsed.name)
        assertEquals(mapOf(AvatarTextureSlots.LOWER_ALPHA to uploadedLowerUuid), parsed.textures)
    }

    @Test
    fun buildAlphaWearableMergesOntoExistingWearablePreservingMetadataAndUntouchedChannels() {
        val existingUpperUuid = UUID.fromString("11111111-aaaa-bbbb-cccc-000000000001")
        val existingLowerUuid = UUID.fromString("11111111-aaaa-bbbb-cccc-000000000002")
        val existingHeadUuid = UUID.fromString("11111111-aaaa-bbbb-cccc-000000000003")
        val updatedLowerUuid = UUID.fromString("22222222-aaaa-bbbb-cccc-000000000002")
        val creatorId = UUID.fromString("cccccccc-1111-2222-3333-444444444444")
        val ownerId = UUID.fromString("dddddddd-1111-2222-3333-444444444444")

        val customPermissions = WearablePermissions(
            baseMask = 0x7fffffffL,
            ownerMask = 0x0008e000L,
            groupMask = 0x00002000L,
            everyoneMask = 0x00000000L,
            nextOwnerMask = 0x00082000L,
            creatorId = creatorId,
            ownerId = ownerId,
            lastOwnerId = creatorId,
            groupId = UUID.fromString("eeeeeeee-1111-2222-3333-444444444444"),
        )
        val customSaleInfo = WearableSaleInfo(saleType = "copy", salePrice = 75)
        val existingParameters = mapOf(901 to 0.42f)
        val existingWearable = LLWearable(
            version = LLWearable.FORMAT_VERSION,
            name = "Full Body Alpha",
            description = "Creator original description",
            permissions = customPermissions,
            saleInfo = customSaleInfo,
            typeCode = WearableType.ALPHA.code,
            parameters = existingParameters,
            textures = linkedMapOf(
                AvatarTextureSlots.UPPER_ALPHA to existingUpperUuid,
                AvatarTextureSlots.LOWER_ALPHA to existingLowerUuid,
                AvatarTextureSlots.HEAD_ALPHA to existingHeadUuid,
            ),
        )

        val merged = AlphaMaskRasterizer.buildAlphaWearable(
            name = "Full Body Alpha",
            uploadedTextureIdsByTeIndex = mapOf(AvatarTextureSlots.LOWER_ALPHA to updatedLowerUuid),
            existingWearable = existingWearable,
        )

        assertEquals(customPermissions, merged.permissions)
        assertEquals(customSaleInfo, merged.saleInfo)
        assertEquals(existingParameters, merged.parameters)
        assertEquals("Creator original description", merged.description)
        assertEquals(
            mapOf(
                AvatarTextureSlots.UPPER_ALPHA to existingUpperUuid,
                AvatarTextureSlots.LOWER_ALPHA to updatedLowerUuid,
                AvatarTextureSlots.HEAD_ALPHA to existingHeadUuid,
            ),
            merged.textures,
        )
    }

    @Test
    fun channelMaskFingerprintTracksPerChannelChangesIndependently() {
        val base = AlphaBodyMapState().applyPreset(AlphaQuickPreset.HIDE_TORSO)
        val upperFp1 = base.channelMaskFingerprint(AlphaMaskChannel.UPPER)
        val lowerFp1 = base.channelMaskFingerprint(AlphaMaskChannel.LOWER)

        // Changing view or mirror flag does not change rasterized channel fingerprints.
        val viewChanged = base.withView(AlphaBodyView.BACK).withMirrorLR(false)
        assertEquals(upperFp1, viewChanged.channelMaskFingerprint(AlphaMaskChannel.UPPER))
        assertEquals(lowerFp1, viewChanged.channelMaskFingerprint(AlphaMaskChannel.LOWER))

        // Modifying a LOWER zone invalidates LOWER but keeps UPPER fingerprint stable.
        val lowerEdited = base.toggleZone(AlphaBodyZone.FOOT_L)
        assertEquals(upperFp1, lowerEdited.channelMaskFingerprint(AlphaMaskChannel.UPPER))
        assertNotEquals(lowerFp1, lowerEdited.channelMaskFingerprint(AlphaMaskChannel.LOWER))

        // Changing feather radius invalidates polygon channels.
        val feathered = base.withFeatherPx(3)
        assertNotEquals(upperFp1, feathered.channelMaskFingerprint(AlphaMaskChannel.UPPER))
    }

    @Test
    fun hideTorsoPresetMasksAvatarBodyMeshTorsoAndPreservesArmsAndHands() {
        val size = AlphaMaskRasterizer.DEFAULT_UPLOAD_SIZE
        val rgba = AlphaMaskRasterizer.rasterizeChannelToRgbaTopDown(
            channel = AlphaMaskChannel.UPPER,
            hiddenZones = SecondLifeAlphaZoneMap.presetHiddenZones(AlphaQuickPreset.HIDE_TORSO),
            size = size,
            featherPx = 0,
        )

        // AvatarBodyMesh torsoRings occupy v_gl = 0.04..0.55 (top-down p.v = 0.45..0.96).
        assertEquals(0, sampleAlpha(rgba, size, u = 0.26f, v = 0.67f)) // Front chest
        assertEquals(0, sampleAlpha(rgba, size, u = 0.26f, v = 0.86f)) // Front abdomen
        assertEquals(0, sampleAlpha(rgba, size, u = 0.74f, v = 0.67f)) // Back torso

        // Arm and hand region (v_gl = 0.58..0.99 -> top-down p.v = 0.01..0.42) stays opaque.
        for (v in listOf(0.01f, 0.10f, 0.22f, 0.35f, 0.42f)) {
            for (u in listOf(0.10f, 0.26f, 0.45f, 0.74f, 0.90f)) {
                assertEquals(
                    "Expected arm/hand pixel ($u, $v) to remain opaque under HIDE_TORSO",
                    255,
                    sampleAlpha(rgba, size, u = u, v = v),
                )
            }
        }
    }

    @Test
    fun hideArmsPresetMasksCanonicalArmAndHandIslandsAndPreservesTorso() {
        val size = AlphaMaskRasterizer.DEFAULT_UPLOAD_SIZE
        val rgba = AlphaMaskRasterizer.rasterizeChannelToRgbaTopDown(
            channel = AlphaMaskChannel.UPPER,
            hiddenZones = SecondLifeAlphaZoneMap.presetHiddenZones(AlphaQuickPreset.HIDE_ARMS),
            size = size,
            featherPx = 0,
        )

        // Canonical arm (u = 0.04..0.60) and hand (u = 0.64..0.96) islands across p.v = 0.01..0.42.
        for (v in listOf(0.02f, 0.15f, 0.28f, 0.41f)) {
            for (u in listOf(0.06f, 0.16f, 0.29f, 0.45f, 0.58f, 0.66f, 0.80f, 0.94f)) {
                assertEquals(
                    "Expected arm/hand pixel ($u, $v) to be transparent under HIDE_ARMS",
                    0,
                    sampleAlpha(rgba, size, u = u, v = v),
                )
            }
        }

        // Torso CHEST, ABDOMEN, and BACK remain opaque.
        assertEquals(255, sampleAlpha(rgba, size, u = 0.26f, v = 0.56f)) // Upper chest center
        assertEquals(255, sampleAlpha(rgba, size, u = 0.26f, v = 0.67f)) // Chest center
        assertEquals(255, sampleAlpha(rgba, size, u = 0.26f, v = 0.86f)) // Abdomen center
        assertEquals(255, sampleAlpha(rgba, size, u = 0.74f, v = 0.67f)) // Back center
        assertEquals(255, sampleAlpha(rgba, size, u = 0.74f, v = 0.88f)) // Lower back center
    }

    @Test
    fun hideFeetPresetMasksAvatarBodyMeshForefootAndToesDownToV099() {
        for (size in listOf(AlphaMaskRasterizer.DEFAULT_PREVIEW_SIZE, AlphaMaskRasterizer.DEFAULT_UPLOAD_SIZE)) {
            val rgba = AlphaMaskRasterizer.rasterizeChannelToRgbaTopDown(
                channel = AlphaMaskChannel.LOWER,
                hiddenZones = SecondLifeAlphaZoneMap.presetHiddenZones(AlphaQuickPreset.HIDE_FEET),
                size = size,
                featherPx = 0,
            )

            // AvatarBodyMesh footRings reach v_gl = 0.01 (top-down p.v = 0.99).
            assertEquals(
                "Left toe (0.20, 0.99) must be transparent at size=$size",
                0,
                sampleAlpha(rgba, size, u = 0.20f, v = 0.99f),
            )
            assertEquals(
                "Right toe (0.75, 0.99) must be transparent at size=$size",
                0,
                sampleAlpha(rgba, size, u = 0.75f, v = 0.99f),
            )
            // Pelvis remains opaque.
            assertEquals(255, sampleAlpha(rgba, size, u = 0.26f, v = 0.16f))
        }
    }

    @Test
    fun coerceZoneForViewMapsTorsoZonesAcrossFrontAndBackViews() {
        assertEquals(AlphaBodyZone.BACK, SecondLifeAlphaZoneMap.coerceZoneForView(AlphaBodyView.BACK, AlphaBodyZone.CHEST))
        assertEquals(AlphaBodyZone.BACK, SecondLifeAlphaZoneMap.coerceZoneForView(AlphaBodyView.BACK, AlphaBodyZone.ABDOMEN))
        assertEquals(AlphaBodyZone.CHEST, SecondLifeAlphaZoneMap.coerceZoneForView(AlphaBodyView.FRONT, AlphaBodyZone.BACK))
        assertEquals(AlphaBodyZone.HEAD, SecondLifeAlphaZoneMap.coerceZoneForView(AlphaBodyView.BACK, AlphaBodyZone.HEAD))
        assertEquals(AlphaBodyZone.HEAD, SecondLifeAlphaZoneMap.coerceZoneForView(AlphaBodyView.FRONT, AlphaBodyZone.HEAD))
        assertEquals(AlphaBodyZone.FOOT_L, SecondLifeAlphaZoneMap.coerceZoneForView(AlphaBodyView.BACK, AlphaBodyZone.FOOT_L))
    }

    @Test
    fun directionalNavigationReachesEveryZoneInFrontAndBackViewsAndRespectsMirroredBack() {
        val directions = listOf(0 to -1, 0 to 1, -1 to 0, 1 to 0)
        for (view in AlphaBodyView.entries) {
            val expectedZones = SecondLifeAlphaZoneMap.silhouettePolygonsFor(view).map { it.zone }.toSet()
            val visited = LinkedHashSet<AlphaBodyZone>()
            val queue = ArrayDeque<AlphaBodyZone>()
            val _ = visited.add(AlphaBodyZone.HEAD)
            queue.addLast(AlphaBodyZone.HEAD)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                for ((dx, dy) in directions) {
                    val next = SecondLifeAlphaZoneMap.nextZoneInDirection(view, current, dx, dy)
                    assertTrue("Zone $next must belong to $view", next in expectedZones)
                    if (visited.add(next)) {
                        queue.addLast(next)
                    }
                }
            }
            assertEquals("All zones in $view must be reachable via D-pad", expectedZones, visited)
        }

        // Verify basic top-down progression and mirrored left/right on BACK view
        assertEquals(
            AlphaBodyZone.NECK,
            SecondLifeAlphaZoneMap.nextZoneInDirection(AlphaBodyView.FRONT, AlphaBodyZone.HEAD, dx = 0, dy = 1),
        )
        assertEquals(
            AlphaBodyZone.HEAD,
            SecondLifeAlphaZoneMap.nextZoneInDirection(AlphaBodyView.FRONT, AlphaBodyZone.HEAD, dx = 0, dy = -1),
        )
        assertEquals(
            AlphaBodyZone.SHOULDER_L,
            SecondLifeAlphaZoneMap.nextZoneInDirection(AlphaBodyView.FRONT, AlphaBodyZone.CHEST, dx = -1, dy = 0),
        )
        assertEquals(
            AlphaBodyZone.SHOULDER_R,
            SecondLifeAlphaZoneMap.nextZoneInDirection(AlphaBodyView.FRONT, AlphaBodyZone.CHEST, dx = 1, dy = 0),
        )
        // On BACK view, anatomical right limbs are on screen-left and anatomical left limbs are on screen-right
        assertEquals(
            AlphaBodyZone.UPPER_ARM_R,
            SecondLifeAlphaZoneMap.nextZoneInDirection(AlphaBodyView.BACK, AlphaBodyZone.BACK, dx = -1, dy = 0),
        )
        assertEquals(
            AlphaBodyZone.UPPER_ARM_L,
            SecondLifeAlphaZoneMap.nextZoneInDirection(AlphaBodyView.BACK, AlphaBodyZone.BACK, dx = 1, dy = 0),
        )
        assertEquals(
            AlphaBodyZone.SHOULDER_R,
            SecondLifeAlphaZoneMap.nextZoneInDirection(AlphaBodyView.BACK, AlphaBodyZone.NECK, dx = -1, dy = 0),
        )
        assertEquals(
            AlphaBodyZone.SHOULDER_L,
            SecondLifeAlphaZoneMap.nextZoneInDirection(AlphaBodyView.BACK, AlphaBodyZone.NECK, dx = 1, dy = 0),
        )
    }

    @Test
    fun multiplyAlphaMasksTopDownPreservesOldAndNewHiddenZonesAndMatchesCompositorRounding() {
        val size = 64
        val existingFeet = AlphaMaskRasterizer.rasterizeChannelToRgbaTopDown(
            channel = AlphaMaskChannel.LOWER,
            hiddenZones = setOf(AlphaBodyZone.FOOT_L, AlphaBodyZone.FOOT_R),
            size = size,
            featherPx = 0,
        )
        val newCalves = AlphaMaskRasterizer.rasterizeChannelToRgbaTopDown(
            channel = AlphaMaskChannel.LOWER,
            hiddenZones = setOf(AlphaBodyZone.CALF_L, AlphaBodyZone.CALF_R),
            size = size,
            featherPx = 0,
        )

        val combined = AlphaMaskRasterizer.multiplyAlphaMasksTopDown(
            existingRgbaTopDown = existingFeet,
            newRgbaTopDown = newCalves,
        )

        assertEquals(size * size * 4, combined.size)
        // Existing hidden feet remain transparent
        assertEquals(0, sampleAlpha(combined, size, u = 0.26f, v = 0.88f))
        assertEquals(0, sampleAlpha(combined, size, u = 0.74f, v = 0.88f))
        // Newly hidden calves become transparent
        assertEquals(0, sampleAlpha(combined, size, u = 0.36f, v = 0.66f))
        // Unaffected pelvis stays opaque
        assertEquals(255, sampleAlpha(combined, size, u = 0.26f, v = 0.16f))

        // Exact AvatarLayerCompositor rounding: ((existingAlpha * newAlpha + 127) / 255)
        val partialExisting = byteArrayOf(
            0, 0, 0, 128.toByte(),
            0, 0, 0, 200.toByte(),
            0, 0, 0, 255.toByte(),
            0, 0, 0, 0,
        )
        val partialNew = byteArrayOf(
            0, 0, 0, 128.toByte(),
            0, 0, 0, 100.toByte(),
            0, 0, 0, 127.toByte(),
            0, 0, 0, 255.toByte(),
        )
        val multiplied = AlphaMaskRasterizer.multiplyAlphaMasksTopDown(partialExisting, partialNew)
        assertEquals(64, multiplied[3].toInt() and 0xFF) // (128 * 128 + 127) / 255 = 64
        assertEquals(78, multiplied[7].toInt() and 0xFF) // (200 * 100 + 127) / 255 = 78
        assertEquals(127, multiplied[11].toInt() and 0xFF) // (255 * 127 + 127) / 255 = 127
        assertEquals(0, multiplied[15].toInt() and 0xFF) // (0 * 255 + 127) / 255 = 0
        // RGB channels mirror alpha for grayscale mask polarity
        assertEquals(64, multiplied[0].toInt() and 0xFF)
        assertEquals(64, multiplied[1].toInt() and 0xFF)
        assertEquals(64, multiplied[2].toInt() and 0xFF)
    }

    @Test
    fun normalizeTextureDataToRgbaTopDownHandlesBottomUpLowerResolutionAndInvalidInputs() {
        val smallDim = 32
        val targetDim = 64
        val topDownSmall = ByteArray(smallDim * smallDim * 4) { 255.toByte() }
        // Hide bottom band (v >= 0.80, feet region) in top-down space, then flip to bottom-up
        val footStartY = (0.80f * smallDim).toInt()
        for (y in footStartY until smallDim) {
            for (x in 0 until smallDim) {
                val off = (y * smallDim + x) * 4
                topDownSmall[off] = 0
                topDownSmall[off + 1] = 0
                topDownSmall[off + 2] = 0
                topDownSmall[off + 3] = 0
            }
        }
        val bottomUpSmall = ByteArray(topDownSmall.size)
        val rowBytes = smallDim * 4
        for (y in 0 until smallDim) {
            val _ = topDownSmall.copyInto(
                destination = bottomUpSmall,
                destinationOffset = y * rowBytes,
                startIndex = (smallDim - 1 - y) * rowBytes,
                endIndex = (smallDim - y) * rowBytes,
            )
        }
        val bottomUpData = TextureData(
            width = smallDim,
            height = smallDim,
            hasAlpha = true,
            levels = listOf(bottomUpSmall),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = false,
        )

        val normalized = AlphaMaskRasterizer.normalizeTextureDataToRgbaTopDown(
            data = bottomUpData,
            targetSize = targetDim,
        )
        assertNotNull(normalized)
        assertEquals(targetDim * targetDim * 4, normalized!!.size)
        // Top-down feet (v = 0.88) must be transparent after bottom-up flip and 32->64 upscale
        assertEquals(0, sampleAlpha(normalized, targetDim, u = 0.26f, v = 0.88f))
        // Top-down pelvis (v = 0.16) must remain opaque
        assertEquals(255, sampleAlpha(normalized, targetDim, u = 0.26f, v = 0.16f))

        // Invalid formats and malformed levels return null
        val compressedData = TextureData(
            width = smallDim,
            height = smallDim,
            hasAlpha = true,
            levels = listOf(bottomUpSmall),
            pixelFormat = TexturePixelFormat.ETC2_EAC_RGBA8,
            isTopDown = true,
        )
        assertNull(AlphaMaskRasterizer.normalizeTextureDataToRgbaTopDown(compressedData, targetDim))

        val truncatedData = TextureData(
            width = smallDim,
            height = smallDim,
            hasAlpha = true,
            levels = listOf(ByteArray(16)),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = true,
        )
        assertNull(AlphaMaskRasterizer.normalizeTextureDataToRgbaTopDown(truncatedData, targetDim))
    }

    @Test
    fun encodeModifiedMasksToJ2kCompositesExistingChannelRgbaBeforeEncoding() {
        val size = 64
        val existingFeet = AlphaMaskRasterizer.rasterizeChannelToRgbaTopDown(
            channel = AlphaMaskChannel.LOWER,
            hiddenZones = setOf(AlphaBodyZone.FOOT_L, AlphaBodyZone.FOOT_R),
            size = size,
            featherPx = 0,
        )
        val calvesState = AlphaBodyMapState(
            hiddenZones = setOf(AlphaBodyZone.CALF_L, AlphaBodyZone.CALF_R),
            featherPx = 0,
        )

        val encoded = AlphaMaskRasterizer.encodeModifiedMasksToJ2k(
            state = calvesState,
            size = size,
            existingChannelRgbaByChannel = mapOf(AlphaMaskChannel.LOWER to existingFeet),
        )
        val lowerJ2k = encoded[AlphaMaskChannel.LOWER]
        assertNotNull(lowerJ2k)

        val decoded = J2kDecoder.decode(lowerJ2k!!)
        assertEquals(size, decoded.width)
        assertEquals(size, decoded.height)
        assertEquals(4, decoded.components)
        assertEquals(0, sampleAlpha(decoded.data, size, u = 0.26f, v = 0.88f))
        assertEquals(0, sampleAlpha(decoded.data, size, u = 0.36f, v = 0.66f))
        assertEquals(255, sampleAlpha(decoded.data, size, u = 0.26f, v = 0.16f))
    }

    private fun sampleAlpha(rgba: ByteArray, size: Int, u: Float, v: Float): Int {
        val x = (u * size).toInt().coerceIn(0, size - 1)
        val y = (v * size).toInt().coerceIn(0, size - 1)
        return rgba[(y * size + x) * 4 + 3].toInt() and 0xFF
    }
}
