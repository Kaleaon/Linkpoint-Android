package app.linkpoint.core

import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.mock.Wire
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Unit tests for full avatar loading: AvatarAppearance / AvatarAnimation wire decoding,
 * Bakes on Mesh (BoM) texture resolution & classic-slot hiding, articulated system body mesh,
 * skeleton rig & attachment anchors, CPU linear-blend skinning, and alpha-mask detection.
 */
class AvatarSystemTest {

    private fun face(texId: UUID) = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)

    private fun simpleTextureEntryBytes(defaultId: UUID, slot: Int, slotId: UUID): ByteArray {
        val w = WireWriter()
        w.uuid(defaultId)
        // SL TextureEntry face mask: big-endian 7-bit varint where bit `slot` is set.
        val mask = 1L shl slot
        val groups = ArrayList<Int>()
        var rem = mask
        do {
            groups += (rem and 0x7FL).toInt()
            rem = rem ushr 7
        } while (rem != 0L)
        for (i in groups.indices.reversed()) {
            val cont = if (i > 0) 0x80 else 0
            w.u8(groups[i] or cont)
        }
        w.uuid(slotId)
        w.u8(0) // end of texture id overrides
        // default RGBA color (4 bytes, inverted alpha) + end
        w.u8(0); w.u8(0); w.u8(0); w.u8(0); w.u8(0)
        // repeatS (float), repeatT (float), offsetS (i16), offsetT (i16), rotation (i16), material (u8), media (u8), glow (u8)
        w.f32(1f); w.u8(0)
        w.f32(1f); w.u8(0)
        w.u16(0); w.u8(0)
        w.u16(0); w.u8(0)
        w.u16(0); w.u8(0)
        w.u8(0); w.u8(0)
        w.u8(0); w.u8(0)
        w.u8(0); w.u8(0)
        return w.toByteArray()
    }

    @Test
    fun avatarAppearanceWireDecodesIntoSceneStore() {
        val avatarId = UUID.randomUUID()
        val bakedUpper = UUID.randomUUID()
        val teBytes = simpleTextureEntryBytes(FaceAppearance.BLANK_ID, AvatarTextureSlots.UPPER_BAKED, bakedUpper)

        val w = WireWriter()
        // Sender block
        w.uuid(avatarId)
        w.u8(0) // IsTrial
        // ObjectData block (Variable 2)
        w.u16(teBytes.size); w.bytes(teBytes)
        // VisualParam block (Variable: 1-byte count + count * u8)
        w.u8(3); w.u8(128); w.u8(64); w.u8(200)
        // AppearanceData block (Variable: 1-byte count + AppearanceVersion, CofVersion, Flags)
        w.u8(1); w.u8(5); w.s32(42); w.u32(0L)
        // AppearanceHover block (Variable: 1-byte count + Vec3)
        w.u8(1); w.f32(0f); w.f32(0f); w.f32(0.15f)

        val parsed = Messages.parse(Msg.AvatarAppearance, w.toByteArray())
        assertTrue("Expected AvatarAppearance, got $parsed", parsed is Incoming.AvatarAppearance)
        val msg = parsed as Incoming.AvatarAppearance
        assertEquals(avatarId, msg.avatarId)
        assertEquals(5, msg.appearanceVersion)
        assertEquals(42, msg.cofVersion)
        assertEquals(0.15f, msg.hoverHeight.z, 1e-5f)
        assertEquals(3, msg.visualParams.size)

        val store = SceneStore()
        store.applyAvatarAppearance(msg.avatarId, msg.textureEntry, msg.visualParams, msg.appearanceVersion, msg.cofVersion, msg.hoverHeight)
        val state = store.avatarAppearance(avatarId)
        assertNotNull(state)
        assertEquals(bakedUpper, AvatarAppearanceResolver.bakedTextureFor(AvatarTextureSlots.UPPER_BAKED, state, null))
        assertEquals(0.15f, state!!.hoverHeight.z, 1e-5f)
    }

    @Test
    fun avatarAnimationWireDecodesAndClassifiesPosture() {
        val avatarId = UUID.randomUUID()
        val walkAnim = UUID.fromString("6ed24bd8-91aa-4b12-ccc7-c97c857ab4e0")
        val sitAnim = UUID.fromString("1a5fe8ac-a804-8a5d-7cbd-56bd83184568")

        val w = WireWriter()
        w.uuid(avatarId)
        w.u8(2) // AnimationList count
        w.uuid(walkAnim); w.s32(1)
        w.uuid(sitAnim); w.s32(2)
        w.u8(0) // AnimationSourceList
        w.u8(0) // PhysicalAvatarEventList

        val parsed = Messages.parse(Msg.AvatarAnimation, w.toByteArray())
        assertTrue("Expected AvatarAnimation, got $parsed", parsed is Incoming.AvatarAnimation)
        val msg = parsed as Incoming.AvatarAnimation
        assertEquals(avatarId, msg.avatarId)
        assertEquals(listOf(walkAnim, sitAnim), msg.animations)
        // Sit has higher posture priority than walk.
        assertEquals(AvatarMotionPose.SIT, AvatarAnimations.classify(msg.animations, 0f))
        assertEquals(AvatarMotionPose.WALK, AvatarAnimations.classify(listOf(walkAnim), 0f))
        assertEquals(AvatarMotionPose.RUN, AvatarAnimations.classify(emptyList(), 5.0f))
        assertEquals(AvatarMotionPose.STAND, AvatarAnimations.classify(emptyList(), 0.0f))
    }

    @Test
    fun bakesOnMeshResolutionAndClassicAutoHide() {
        val avatarId = UUID.randomUUID()
        val headTex = UUID.randomUUID()
        val upperTex = UUID.randomUUID()
        val lowerFallback = UUID.randomUUID()

        val avatarTe = TextureEntry(
            face(FaceAppearance.BLANK_ID),
            mapOf(
                AvatarTextureSlots.HEAD_BAKED to face(headTex),
                AvatarTextureSlots.UPPER_BAKED to face(upperTex),
                AvatarTextureSlots.LOWER_PANTS to face(lowerFallback),
                AvatarTextureSlots.EYES_BAKED to face(AvatarTextureSlots.IMG_INVISIBLE),
            ),
        )
        val state = AvatarAppearanceState(avatarId, textures = avatarTe)

        val resolvedHead = AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.BOM_HEAD, state, null)
        assertTrue(resolvedHead.isBom)
        assertFalse(resolvedHead.isInvisible)
        assertEquals(headTex, resolvedHead.textureId)
        assertEquals(AvatarTextureSlots.HEAD_BAKED, resolvedHead.bomSlot)

        // Fallback to classic layer slot when baked slot isn't present.
        val resolvedLower = AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.BOM_LOWER, state, null)
        assertTrue(resolvedLower.isBom)
        assertEquals(lowerFallback, resolvedLower.textureId)

        // Baked slot carrying IMG_INVISIBLE marks invisible.
        val resolvedEyes = AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.BOM_EYES, state, null)
        assertTrue(resolvedEyes.isBom)
        assertTrue(resolvedEyes.isInvisible)
        assertNull(resolvedEyes.textureId)

        // Direct IMG_INVISIBLE and Second Life TEXTURE_TRANSPARENT (8dcd4a48-...) on attachment/prim faces.
        val resolvedCut = AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.IMG_INVISIBLE, state, null)
        assertFalse(resolvedCut.isBom)
        assertTrue(resolvedCut.isInvisible)
        assertTrue(AvatarTextureSlots.isInvisibleTexture(AvatarTextureSlots.IMG_INVISIBLE))
        assertTrue(AvatarTextureSlots.isInvisibleTexture(AvatarTextureSlots.IMG_TRANSPARENT))
        assertFalse(AvatarTextureSlots.isInvisibleTexture(headTex))

        val resolvedTransparent = AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.IMG_TRANSPARENT, state, null)
        assertFalse(resolvedTransparent.isBom)
        assertTrue(resolvedTransparent.isInvisible)
        assertNull(resolvedTransparent.textureId)

        val transparentBakedState = AvatarAppearanceState(
            avatarId,
            textures = TextureEntry(
                face(FaceAppearance.BLANK_ID),
                mapOf(AvatarTextureSlots.HEAD_BAKED to face(AvatarTextureSlots.IMG_TRANSPARENT)),
            ),
        )
        val resolvedBomTransparent = AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.BOM_HEAD, transparentBakedState, null)
        assertTrue(resolvedBomTransparent.isBom)
        assertTrue(resolvedBomTransparent.isInvisible)
        assertNull(resolvedBomTransparent.textureId)

        // BoM mesh body referencing BOM_UPPER + BOM_LOWER auto-hides those classic body slots.
        val meshBody = SimObject(
            localId = 200L,
            fullId = UUID.randomUUID(),
            parentId = 100L,
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
            textures = TextureEntry(
                face(FaceAppearance.BLANK_ID),
                mapOf(0 to face(AvatarTextureSlots.BOM_UPPER), 1 to face(AvatarTextureSlots.BOM_LOWER)),
            ),
            attachmentPoint = 2,
        )
        val hidden = AvatarAppearanceResolver.hiddenClassicSlots(listOf(meshBody))
        assertTrue(AvatarTextureSlots.UPPER_BAKED in hidden)
        assertTrue(AvatarTextureSlots.LOWER_BAKED in hidden)
        assertFalse(AvatarTextureSlots.HEAD_BAKED in hidden)
    }

    @Test
    fun avatarTextureSlotsMatchOfficialETextureIndexAndResolveExtendedBomSlots() {
        // Verify all 11 baked BoM slot indices match Second Life's LLAvatarAppearanceDefines::ETextureIndex.
        assertEquals(8, AvatarTextureSlots.HEAD_BAKED)
        assertEquals(9, AvatarTextureSlots.UPPER_BAKED)
        assertEquals(10, AvatarTextureSlots.LOWER_BAKED)
        assertEquals(11, AvatarTextureSlots.EYES_BAKED)
        assertEquals(19, AvatarTextureSlots.SKIRT_BAKED)
        assertEquals(20, AvatarTextureSlots.HAIR_BAKED)
        assertEquals(40, AvatarTextureSlots.LEFTARM_BAKED)
        assertEquals(41, AvatarTextureSlots.LEFTLEG_BAKED)
        assertEquals(42, AvatarTextureSlots.AUX1_BAKED)
        assertEquals(43, AvatarTextureSlots.AUX2_BAKED)
        assertEquals(44, AvatarTextureSlots.AUX3_BAKED)

        // Verify classic fallback slot indices (including the 4 clothing/bodypaint slots).
        assertEquals(0, AvatarTextureSlots.HEAD_BODYPAINT)
        assertEquals(1, AvatarTextureSlots.UPPER_SHIRT)
        assertEquals(2, AvatarTextureSlots.LOWER_PANTS)
        assertEquals(3, AvatarTextureSlots.EYES_IRIS)
        assertEquals(4, AvatarTextureSlots.HAIR)
        assertEquals(5, AvatarTextureSlots.UPPER_BODYPAINT)
        assertEquals(6, AvatarTextureSlots.LOWER_BODYPAINT)
        assertEquals(18, AvatarTextureSlots.SKIRT)

        // Verify AvatarAppearanceResolver resolves extended baked slots 19, 20, and 40..44.
        val avatarId = UUID.randomUUID()
        val extendedBomCases = listOf(
            Triple(AvatarTextureSlots.BOM_SKIRT, AvatarTextureSlots.SKIRT_BAKED, UUID.randomUUID()),
            Triple(AvatarTextureSlots.BOM_HAIR, AvatarTextureSlots.HAIR_BAKED, UUID.randomUUID()),
            Triple(AvatarTextureSlots.BOM_LEFTARM, AvatarTextureSlots.LEFTARM_BAKED, UUID.randomUUID()),
            Triple(AvatarTextureSlots.BOM_LEFTLEG, AvatarTextureSlots.LEFTLEG_BAKED, UUID.randomUUID()),
            Triple(AvatarTextureSlots.BOM_AUX1, AvatarTextureSlots.AUX1_BAKED, UUID.randomUUID()),
            Triple(AvatarTextureSlots.BOM_AUX2, AvatarTextureSlots.AUX2_BAKED, UUID.randomUUID()),
            Triple(AvatarTextureSlots.BOM_AUX3, AvatarTextureSlots.AUX3_BAKED, UUID.randomUUID()),
        )
        val extendedTe = TextureEntry(
            face(FaceAppearance.BLANK_ID),
            extendedBomCases.associate { (_, slot, texId) -> slot to face(texId) },
        )
        val state = AvatarAppearanceState(avatarId, textures = extendedTe)
        for ((bomUuid, expectedSlot, expectedTex) in extendedBomCases) {
            assertEquals(expectedTex, AvatarAppearanceResolver.bakedTextureFor(expectedSlot, state, null))
            val resolved = AvatarAppearanceResolver.resolveTexture(bomUuid, state, null)
            assertTrue("Expected isBom for slot $expectedSlot", resolved.isBom)
            assertFalse("Expected visible for slot $expectedSlot", resolved.isInvisible)
            assertEquals(expectedSlot, resolved.bomSlot)
            assertEquals(expectedTex, resolved.textureId)
        }

        // Verify classic fallback checks clothing (UPPER_SHIRT=1, LOWER_PANTS=2) before bodypaint (5, 6).
        val shirtTex = UUID.randomUUID()
        val upperPaintTex = UUID.randomUUID()
        val pantsTex = UUID.randomUUID()
        val lowerPaintTex = UUID.randomUUID()
        val bothLayersState = AvatarAppearanceState(
            avatarId,
            textures = TextureEntry(
                face(FaceAppearance.BLANK_ID),
                mapOf(
                    1 to face(shirtTex),
                    5 to face(upperPaintTex),
                    2 to face(pantsTex),
                    6 to face(lowerPaintTex),
                ),
            ),
        )
        assertEquals(shirtTex, AvatarAppearanceResolver.bakedTextureFor(AvatarTextureSlots.UPPER_BAKED, bothLayersState, null))
        assertEquals(pantsTex, AvatarAppearanceResolver.bakedTextureFor(AvatarTextureSlots.LOWER_BAKED, bothLayersState, null))

        val bodypaintOnlyState = AvatarAppearanceState(
            avatarId,
            textures = TextureEntry(
                face(FaceAppearance.BLANK_ID),
                mapOf(
                    5 to face(upperPaintTex),
                    6 to face(lowerPaintTex),
                ),
            ),
        )
        assertEquals(upperPaintTex, AvatarAppearanceResolver.bakedTextureFor(AvatarTextureSlots.UPPER_BAKED, bodypaintOnlyState, null))
        assertEquals(lowerPaintTex, AvatarAppearanceResolver.bakedTextureFor(AvatarTextureSlots.LOWER_BAKED, bodypaintOnlyState, null))
    }

    @Test
    fun textureEntryRoundTripsExtendedBakedSlotsAndClamps64BitFaceMask() {
        val defaultTex = FaceAppearance.BLANK_ID
        val validFaces = mapOf(
            AvatarTextureSlots.SKIRT_BAKED to UUID.randomUUID(),
            AvatarTextureSlots.HAIR_BAKED to UUID.randomUUID(),
            AvatarTextureSlots.LEFTARM_BAKED to UUID.randomUUID(),
            AvatarTextureSlots.LEFTLEG_BAKED to UUID.randomUUID(),
            AvatarTextureSlots.AUX1_BAKED to UUID.randomUUID(),
            AvatarTextureSlots.AUX2_BAKED to UUID.randomUUID(),
            AvatarTextureSlots.AUX3_BAKED to UUID.randomUUID(),
            63 to UUID.randomUUID(),
        )
        val withOutOfRange = validFaces.mapValues { (_, id) -> face(id) } + mapOf(
            -1 to face(UUID.randomUUID()),
            64 to face(UUID.randomUUID()),
        )
        val original = TextureEntry(face(defaultTex), withOutOfRange)
        val encoded = original.serialize()
        val parsed = TextureEntry.parse(encoded)
        assertNotNull(parsed)

        for ((slot, expectedId) in validFaces) {
            assertTrue("Expected slot $slot in explicitFaces after round-trip", slot in parsed!!.explicitFaces)
            assertEquals("Slot $slot texture mismatch after round-trip", expectedId, parsed.face(slot).textureId)
        }
        // Bit 63 must not wrap `1L shl 64` onto face 0, and out-of-range faces must be dropped.
        assertFalse("Bit 63 must not wrap into face 0", 0 in parsed!!.explicitFaces)
        assertEquals(defaultTex, parsed.face(0).textureId)
        assertFalse(-1 in parsed.explicitFaces)
        assertFalse(64 in parsed.explicitFaces)
    }

    @Test
    fun rigCoversAllBodyAttachmentPointsAndDistinctMotionPoses() {
        val stand = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0f, motion = AvatarMotionPose.STAND, phaseSeconds = 0f)
        val walk = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0f, motion = AvatarMotionPose.WALK, phaseSeconds = 0.35f)
        val sit = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0f, motion = AvatarMotionPose.SIT, phaseSeconds = 0f)
        val hover = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0.25f, motion = AvatarMotionPose.STAND, phaseSeconds = 0f)

        // Every joint matrix has finite values.
        for (j in AvatarRig.JOINTS) {
            val m = stand.jointMatrix(j.name)
            assertNotNull("missing matrix for joint ${j.name}", m)
            for (v in m!!) assertTrue("non-finite matrix entry on joint ${j.name}", v.isFinite())
        }

        // Hover shifts skeleton up by hoverZ.
        val pelvisStand = stand.jointPosition("mPelvis")
        val pelvisHover = hover.jointPosition("mPelvis")
        assertEquals(0.25f, pelvisHover.z - pelvisStand.z, 1e-4f)

        // Walk moves knee/ankle relative to stand; sit lowers pelvis.
        val ankleDelta = (walk.jointPosition("mAnkleLeft") - stand.jointPosition("mAnkleLeft")).length()
        assertTrue("walking should move the ankle (delta=$ankleDelta)", ankleDelta > 0.05f)
        val sitPelvis = sit.jointPosition("mPelvis")
        assertTrue("sitting lowers pelvis", sitPelvis.z < pelvisStand.z - 0.1f)

        // Every non-HUD attachment point resolves to a valid anchor.
        for (pt in AttachmentPoint.ALL) {
            if (AttachmentPoint.isHud(pt.id)) continue
            assertTrue("missing anchor for body attachment point ${pt.id} (${pt.name})", pt.id in AvatarRig.ATTACHMENT_ANCHORS)
            val (pos, rot) = stand.attachmentTransform(pt.id)
            assertTrue(pos.x.isFinite() && pos.y.isFinite() && pos.z.isFinite())
            assertTrue(rot.w.isFinite())
        }
    }

    @Test
    fun avatarBodyMeshHasFourSkinnedFacesWithValidGeometry() {
        assertEquals(4, AvatarBodyMesh.FACES.size)
        assertEquals(4, AvatarBodyMesh.FACE_TO_BAKED_SLOT.size)
        for ((i, f) in AvatarBodyMesh.FACES.withIndex()) {
            assertEquals(i, f.faceIndex)
            assertTrue("face $i must be rigged", f.isRigged)
            assertTrue("face $i must have vertices", f.vertexCount > 20)
            assertEquals(0, f.indices.size % 3)
            for (idx in f.indices) assertTrue(idx in 0 until f.vertexCount)
            for (u in f.uvs) assertTrue("UV out of range: $u", u in 0f..1f)
            // Normals must be finite and unit-length.
            for (v in 0 until f.vertexCount) {
                val nx = f.normals[v * 3]; val ny = f.normals[v * 3 + 1]; val nz = f.normals[v * 3 + 2]
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                assertEquals("face $i vertex $v normal unit length", 1f, len, 1e-3f)
            }
        }

        // Skin across every motion pose and verify finite, non-collapsed bounds.
        for (motion in AvatarMotionPose.entries) {
            val pose = AvatarRig.computePose(1.8f, 0f, motion, 0.4f)
            val skinned = AvatarBodyMesh.skinFor(pose)
            assertEquals(4, skinned.size)
            var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
            for (face in skinned) {
                for (p in face.positions) assertTrue("skinned position finite in $motion", p.isFinite())
                var k = 2
                while (k < face.positions.size) {
                    minZ = minOf(minZ, face.positions[k])
                    maxZ = maxOf(maxZ, face.positions[k])
                    k += 3
                }
            }
            assertTrue("avatar height sensible in $motion (${maxZ - minZ}m)", maxZ - minZ in 0.9f..2.2f)
        }
    }

    @Test
    fun meshSkinnerDeformsRiggedLimbAndHandlesUnknownJoints() {
        val decoded = LlMesh.decode(Wire.riggedLimbMesh(listOf("mShoulderLeft", "mElbowLeft", "mWristLeft", "custom_unknown_bone")))
        val skin = decoded.skin!!
        val face = decoded.faces.single()

        val stand = AvatarRig.computePose(1.8f, 0f, AvatarMotionPose.STAND, 0f)
        val walk = AvatarRig.computePose(1.8f, 0f, AvatarMotionPose.WALK, 0.35f)

        val skinnedStand = MeshSkinner.skinFace(face, skin, stand)
        val skinnedWalk = MeshSkinner.skinFace(face, skin, walk)

        assertEquals(face.positions.size, skinnedStand.positions.size)
        for (p in skinnedStand.positions) assertTrue(p.isFinite())
        for (n in skinnedStand.normals) assertTrue(n.isFinite())

        var maxDiff = 0f
        for (i in skinnedStand.positions.indices) {
            maxDiff = maxOf(maxDiff, abs(skinnedWalk.positions[i] - skinnedStand.positions[i]))
        }
        assertTrue("walking arm swing must deform rigged arm vertices (maxDiff=$maxDiff)", maxDiff > 0.02f)
    }

    @Test
    fun textureOpsFlagsFullyTransparentAlphaMasks() {
        val allZeroAlpha = J2kImage(2, 2, 4, byteArrayOf(
            200.toByte(), 150.toByte(), 120.toByte(), 0,
            200.toByte(), 150.toByte(), 120.toByte(), 0,
            200.toByte(), 150.toByte(), 120.toByte(), 0,
            200.toByte(), 150.toByte(), 120.toByte(), 0,
        ))
        val tdTransparent = TextureOps.fromImage(allZeroAlpha)
        assertTrue(tdTransparent.hasAlpha)
        assertTrue(tdTransparent.isFullyTransparent)

        val partialAlpha = J2kImage(2, 2, 4, byteArrayOf(
            200.toByte(), 150.toByte(), 120.toByte(), 0,
            200.toByte(), 150.toByte(), 120.toByte(), 255.toByte(),
            200.toByte(), 150.toByte(), 120.toByte(), 0,
            200.toByte(), 150.toByte(), 120.toByte(), 128.toByte(),
        ))
        val tdPartial = TextureOps.fromImage(partialAlpha)
        assertTrue(tdPartial.hasAlpha)
        assertFalse(tdPartial.isFullyTransparent)

        val rgbOpaque = J2kImage(1, 1, 3, byteArrayOf(100, 100, 100))
        val tdOpaque = TextureOps.fromImage(rgbOpaque)
        assertFalse(tdOpaque.hasAlpha)
        assertFalse(tdOpaque.isFullyTransparent)
    }

    @Test
    fun fittedMeshCollisionVolumeScaleCancelsInverseBindScale() {
        val pose = AvatarRig.computePose(avatarScaleZ = AvatarRig.REST_HEIGHT, hoverZ = 0f, motion = AvatarMotionPose.STAND, phaseSeconds = 0f)
        val pelvisDef = AvatarRig.JOINTS.first { it.name == "PELVIS" }
        val pecDef = AvatarRig.JOINTS.first { it.name == "LEFT_PEC" }
        val pelvisWorld = pose.jointMatrix("PELVIS")!!
        val pecWorld = pose.jointMatrix("LEFT_PEC")!!

        // Build SL-standard fitted-mesh inverseBindMatrix = inverse(T * S) where S = diag(j.scale).
        fun slFittedIbm(world: FloatArray, scale: Vec3): FloatArray {
            val ix = 1f / scale.x
            val iy = 1f / scale.y
            val iz = 1f / scale.z
            val tx = world[12]
            val ty = world[13]
            val tz = world[14]
            return floatArrayOf(
                ix, 0f, 0f, 0f,
                0f, iy, 0f, 0f,
                0f, 0f, iz, 0f,
                -tx * ix, -ty * iy, -tz * iz, 1f,
            )
        }

        // Unit-scale inverseBindMatrix = inverse(T) without collision volume scale baked in.
        fun unitIbm(world: FloatArray): FloatArray = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            -world[12], -world[13], -world[14], 1f,
        )

        val identity4 = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )

        val fittedSkin = LlMesh.MeshSkin(
            bindShape = identity4,
            jointNames = listOf("PELVIS", "LEFT_PEC"),
            inverseBind = listOf(slFittedIbm(pelvisWorld, pelvisDef.scale), slFittedIbm(pecWorld, pecDef.scale)),
            altInverseBind = emptyList(),
            pelvisOffset = 0f,
        )
        val fittedPalette = MeshSkinner.palette(fittedSkin, pose)
        for (j in 0..1) {
            val m = fittedPalette[j]
            // Diagonal must be ~1.0 (not 8x–20x exploded!).
            assertEquals("fitted joint $j X scale", 1f, m[0], 1e-3f)
            assertEquals("fitted joint $j Y scale", 1f, m[5], 1e-3f)
            assertEquals("fitted joint $j Z scale", 1f, m[10], 1e-3f)
            assertEquals("fitted joint $j tx", 0f, m[12], 1e-3f)
            assertEquals("fitted joint $j ty", 0f, m[13], 1e-3f)
            assertEquals("fitted joint $j tz", 0f, m[14], 1e-3f)
        }

        val unitSkin = LlMesh.MeshSkin(
            bindShape = identity4,
            jointNames = listOf("PELVIS", "LEFT_PEC"),
            inverseBind = listOf(unitIbm(pelvisWorld), unitIbm(pecWorld)),
            altInverseBind = emptyList(),
            pelvisOffset = 0f,
        )
        val unitPalette = MeshSkinner.palette(unitSkin, pose)
        for (j in 0..1) {
            val m = unitPalette[j]
            assertEquals("unit-IBM joint $j X scale", 1f, m[0], 1e-3f)
            assertEquals("unit-IBM joint $j Y scale", 1f, m[5], 1e-3f)
            assertEquals("unit-IBM joint $j Z scale", 1f, m[10], 1e-3f)
        }
    }

    @Test
    fun fittedMeshCollisionVolumesCancelScaleForCentimeterAndVolumeOnlyMeshes() {
        val pose = AvatarRig.computePose(avatarScaleZ = AvatarRig.REST_HEIGHT, hoverZ = 0f, motion = AvatarMotionPose.STAND, phaseSeconds = 0f)
        val mChestWorld = pose.jointMatrix("mChest")!!
        val chestDef = AvatarRig.JOINTS.first { it.name == "CHEST" }
        val chestWorld = pose.jointMatrix("CHEST")!!
        val upperBackDef = AvatarRig.JOINTS.first { it.name == "UPPER_BACK" }
        val upperBackWorld = pose.jointMatrix("UPPER_BACK")!!
        val pecDef = AvatarRig.JOINTS.first { it.name == "LEFT_PEC" }
        val pecWorld = pose.jointMatrix("LEFT_PEC")!!
        val neckDef = AvatarRig.JOINTS.first { it.name == "NECK" }
        val neckWorld = pose.jointMatrix("NECK")!!

        fun diagScale4(s: Float) = floatArrayOf(
            s, 0f, 0f, 0f,
            0f, s, 0f, 0f,
            0f, 0f, s, 0f,
            0f, 0f, 0f, 1f,
        )

        fun scaledFittedIbm(world: FloatArray, scale: Vec3, unit: Float): FloatArray {
            val ix = unit / scale.x
            val iy = unit / scale.y
            val iz = unit / scale.z
            val tx = world[12] / unit
            val ty = world[13] / unit
            val tz = world[14] / unit
            return floatArrayOf(
                ix, 0f, 0f, 0f,
                0f, iy, 0f, 0f,
                0f, 0f, iz, 0f,
                -tx * ix, -ty * iy, -tz * iz, 1f,
            )
        }

        fun scaledUnitIbm(world: FloatArray, unit: Float): FloatArray {
            val tx = world[12] / unit
            val ty = world[13] / unit
            val tz = world[14] / unit
            return floatArrayOf(
                unit, 0f, 0f, 0f,
                0f, unit, 0f, 0f,
                0f, 0f, unit, 0f,
                -tx * unit, -ty * unit, -tz * unit, 1f,
            )
        }

        // 1. Centimeter-authored fitted mesh (u = 0.01, bindShape = 100) mixing m* bone + collision volumes + "BACK" alias.
        val cmMixedSkin = LlMesh.MeshSkin(
            bindShape = diagScale4(100f),
            jointNames = listOf("mChest", "CHEST", "LEFT_PEC", "BACK"),
            inverseBind = listOf(
                scaledUnitIbm(mChestWorld, 0.01f),
                scaledFittedIbm(chestWorld, chestDef.scale, 0.01f),
                scaledFittedIbm(pecWorld, pecDef.scale, 0.01f),
                scaledFittedIbm(upperBackWorld, upperBackDef.scale, 0.01f),
            ),
            altInverseBind = emptyList(),
            pelvisOffset = 0f,
        )
        val cmMixedPal = MeshSkinner.palette(cmMixedSkin, pose)
        for (j in cmMixedPal.indices) {
            val m = cmMixedPal[j]
            assertEquals("cm-mixed joint $j X scale", 1f, m[0], 1e-3f)
            assertEquals("cm-mixed joint $j Y scale", 1f, m[5], 1e-3f)
            assertEquals("cm-mixed joint $j Z scale", 1f, m[10], 1e-3f)
            assertEquals("cm-mixed joint $j tx", 0f, m[12], 1e-3f)
            assertEquals("cm-mixed joint $j ty", 0f, m[13], 1e-3f)
            assertEquals("cm-mixed joint $j tz", 0f, m[14], 1e-3f)
        }

        // 2. Collision-volume-only cm-authored fitted mesh (zero m* bones): CHEST anisotropy infers u = 0.01 for LEFT_PEC too.
        val cmVolOnlySkin = LlMesh.MeshSkin(
            bindShape = diagScale4(100f),
            jointNames = listOf("CHEST", "LEFT_PEC"),
            inverseBind = listOf(
                scaledFittedIbm(chestWorld, chestDef.scale, 0.01f),
                scaledFittedIbm(pecWorld, pecDef.scale, 0.01f),
            ),
            altInverseBind = emptyList(),
            pelvisOffset = 0f,
        )
        val cmVolOnlyPal = MeshSkinner.palette(cmVolOnlySkin, pose)
        for (j in cmVolOnlyPal.indices) {
            val m = cmVolOnlyPal[j]
            assertEquals("cm-vol-only joint $j X scale", 1f, m[0], 1e-3f)
            assertEquals("cm-vol-only joint $j Y scale", 1f, m[5], 1e-3f)
            assertEquals("cm-vol-only joint $j Z scale", 1f, m[10], 1e-3f)
        }

        // 3. Single isotropic collision volume (NECK) in cm space cancels via combined ibm * bindShape check.
        val cmNeckOnlySkin = LlMesh.MeshSkin(
            bindShape = diagScale4(100f),
            jointNames = listOf("NECK"),
            inverseBind = listOf(scaledFittedIbm(neckWorld, neckDef.scale, 0.01f)),
            altInverseBind = emptyList(),
            pelvisOffset = 0f,
        )
        val cmNeckPal = MeshSkinner.palette(cmNeckOnlySkin, pose)[0]
        assertEquals("cm-neck X scale", 1f, cmNeckPal[0], 1e-3f)
        assertEquals("cm-neck Y scale", 1f, cmNeckPal[5], 1e-3f)
        assertEquals("cm-neck Z scale", 1f, cmNeckPal[10], 1e-3f)

        // 4. Unit-IBM collision volume scaled up (u = 100, bindShape = 0.01) must NOT be falsely shrunk.
        val unitScaledSkin = LlMesh.MeshSkin(
            bindShape = diagScale4(0.01f),
            jointNames = listOf("mChest", "CHEST"),
            inverseBind = listOf(
                scaledUnitIbm(mChestWorld, 100f),
                scaledUnitIbm(chestWorld, 100f),
            ),
            altInverseBind = emptyList(),
            pelvisOffset = 0f,
        )
        val unitScaledPal = MeshSkinner.palette(unitScaledSkin, pose)
        for (j in unitScaledPal.indices) {
            val m = unitScaledPal[j]
            assertEquals("unit-scaled joint $j X scale", 1f, m[0], 1e-3f)
            assertEquals("unit-scaled joint $j Y scale", 1f, m[5], 1e-3f)
            assertEquals("unit-scaled joint $j Z scale", 1f, m[10], 1e-3f)
        }

        // 5. Malformed row-3 entries in bindShape/inverseBind are always sanitized to affine (0, 0, 0, 1).
        val badRow3Bind = diagScale4(1f).also {
            it[3] = 0.25f; it[7] = -0.5f; it[11] = 0.1f; it[15] = 0.1f
        }
        val badRow3Skin = LlMesh.MeshSkin(
            bindShape = badRow3Bind,
            jointNames = listOf("mChest"),
            inverseBind = listOf(scaledUnitIbm(mChestWorld, 1f)),
            altInverseBind = emptyList(),
            pelvisOffset = 0f,
        )
        val sanitized = MeshSkinner.palette(badRow3Skin, pose)[0]
        assertEquals(0f, sanitized[3], 1e-6f)
        assertEquals(0f, sanitized[7], 1e-6f)
        assertEquals(0f, sanitized[11], 1e-6f)
        assertEquals(1f, sanitized[15], 1e-6f)
    }

    @Test
    fun proceduralPelvisOffsetSuppressedWhenAnimDrivesPelvis() {
        val stand = AvatarRig.computePose(avatarScaleZ = AvatarRig.REST_HEIGHT, motion = AvatarMotionPose.STAND)
        val proceduralSit = AvatarRig.computePose(avatarScaleZ = AvatarRig.REST_HEIGHT, motion = AvatarMotionPose.SIT)
        val animDrivenSit = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.SIT,
            blendedPose = BlendedPose(
                rotations = emptyMap(),
                positions = mapOf("mPelvis" to Vec3(0f, 0f, -0.10f)),
            ),
        )
        // Procedural sit drops pelvis ~0.30m; anim-driven sit uses only the .anim pelvis delta (-0.10m).
        assertTrue(proceduralSit.jointPosition("mPelvis").z < stand.jointPosition("mPelvis").z - 0.25f)
        assertEquals(
            stand.jointPosition("mPelvis").z - 0.10f,
            animDrivenSit.jointPosition("mPelvis").z,
            1e-3f,
        )
    }

    @Test
    fun progressiveBomClassicSlotHidingWaitsForReadyAttachments() {
        val meshHead = SimObject(
            localId = 301L,
            fullId = UUID.randomUUID(),
            parentId = 100L,
            pcode = PCode.PRIM,
            textures = TextureEntry(face(FaceAppearance.BLANK_ID), mapOf(0 to face(AvatarTextureSlots.BOM_HEAD))),
            attachmentPoint = 2,
        )
        val meshBody = SimObject(
            localId = 302L,
            fullId = UUID.randomUUID(),
            parentId = 100L,
            pcode = PCode.PRIM,
            textures = TextureEntry(
                face(FaceAppearance.BLANK_ID),
                mapOf(0 to face(AvatarTextureSlots.BOM_UPPER), 1 to face(AvatarTextureSlots.BOM_LOWER)),
            ),
            attachmentPoint = 2,
        )

        // Nothing loaded yet -> keep entire classic body visible (no headless/invisible gap).
        assertTrue(AvatarAppearanceResolver.hiddenClassicSlots(listOf(meshHead, meshBody), readyAttachmentIds = emptySet()).isEmpty())

        // Head finishes downloading -> only classic head hides while body waits.
        val headReady = AvatarAppearanceResolver.hiddenClassicSlots(listOf(meshHead, meshBody), readyAttachmentIds = setOf(301L))
        assertEquals(setOf(AvatarTextureSlots.HEAD_BAKED), headReady)

        // Both ready -> head, upper, and lower classic slots hide.
        val bothReady = AvatarAppearanceResolver.hiddenClassicSlots(listOf(meshHead, meshBody), readyAttachmentIds = setOf(301L, 302L))
        assertEquals(
            setOf(AvatarTextureSlots.HEAD_BAKED, AvatarTextureSlots.UPPER_BAKED, AvatarTextureSlots.LOWER_BAKED),
            bothReady,
        )
    }

    @Test
    fun sceneStorePreservesBakedAppearanceAcrossTerseUpdatesAndClearsOnKill() {
        val store = SceneStore()
        val avatarId = UUID.randomUUID()
        val headTex = UUID.randomUUID()
        val upperTex = UUID.randomUUID()
        val newUpperTex = UUID.randomUUID()

        val initialTe = TextureEntry(
            face(FaceAppearance.BLANK_ID),
            mapOf(
                AvatarTextureSlots.HEAD_BAKED to face(headTex),
                AvatarTextureSlots.UPPER_BAKED to face(upperTex),
            ),
        )
        // Non-authoritative terse update with placeholder slots must NOT wipe known baked textures.
        val tersePartial = TextureEntry(
            face(AvatarTextureSlots.IMG_DEFAULT_AVATAR),
            mapOf(AvatarTextureSlots.UPPER_BAKED to face(FaceAppearance.NULL_ID)),
        )
        val mergedNonAuth = AvatarAppearanceResolver.mergeTextureEntries(
            previous = initialTe,
            incoming = tersePartial,
            authoritative = false,
        )!!
        assertEquals(headTex, mergedNonAuth.face(AvatarTextureSlots.HEAD_BAKED).textureId)
        assertEquals(upperTex, mergedNonAuth.face(AvatarTextureSlots.UPPER_BAKED).textureId)

        // Authoritative AvatarAppearance updates concrete slots (including IMG_INVISIBLE) while keeping known slots over placeholders.
        val rebakeTe = TextureEntry(
            face(FaceAppearance.BLANK_ID),
            mapOf(
                AvatarTextureSlots.HEAD_BAKED to face(AvatarTextureSlots.IMG_INVISIBLE),
                AvatarTextureSlots.UPPER_BAKED to face(newUpperTex),
                AvatarTextureSlots.LOWER_BAKED to face(AvatarTextureSlots.IMG_DEFAULT_AVATAR),
            ),
        )
        val mergedAuth = AvatarAppearanceResolver.mergeTextureEntries(
            previous = initialTe,
            incoming = rebakeTe,
            authoritative = true,
        )!!
        assertEquals(AvatarTextureSlots.IMG_INVISIBLE, mergedAuth.face(AvatarTextureSlots.HEAD_BAKED).textureId)
        assertEquals(newUpperTex, mergedAuth.face(AvatarTextureSlots.UPPER_BAKED).textureId)

        // End-to-end SceneStore: applyAvatarAppearance merges across packets and KillObject cleans up stale state.
        store.putForTest(
            SimObject(
                localId = 50L,
                fullId = avatarId,
                pcode = PCode.AVATAR,
                textures = initialTe,
            ),
        )
        store.applyAvatarAppearance(
            avatarId,
            simpleTextureEntryBytes(FaceAppearance.BLANK_ID, AvatarTextureSlots.HEAD_BAKED, headTex),
            ByteArray(0), 1, 1, Vec3.ZERO,
        )
        store.applyAvatarAppearance(
            avatarId,
            simpleTextureEntryBytes(FaceAppearance.BLANK_ID, AvatarTextureSlots.UPPER_BAKED, newUpperTex),
            ByteArray(0), 2, 2, Vec3.ZERO,
        )
        val afterSecondPacket = store.avatarAppearance(avatarId)!!
        assertEquals(headTex, AvatarAppearanceResolver.bakedTextureFor(AvatarTextureSlots.HEAD_BAKED, afterSecondPacket, null))
        assertEquals(newUpperTex, AvatarAppearanceResolver.bakedTextureFor(AvatarTextureSlots.UPPER_BAKED, afterSecondPacket, null))

        // KillObject removes both the avatar object and its cached avatarAppearance entry.
        val killWriter = WireWriter().apply { u8(1); u32(50L) }
        store.process(app.linkpoint.core.net.Received(Msg.KillObject, killWriter.toByteArray()))
        assertNull(store.get(50L))
        assertNull(store.avatarAppearance(avatarId))
    }

    @Test
    fun altInverseBindJointOverridesShiftRigBonesSafely() {
        fun matWithTrans(x: Float, y: Float, z: Float) = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            x, y, z, 1f,
        )
        val idMat = matWithTrans(0f, 0f, 0f)
        val skin = LlMesh.MeshSkin(
            jointNames = listOf(
                "mPelvis",        // root: must be ignored
                "PELVIS",         // collision volume: must be ignored
                "mFaceJaw",       // valid Bento facial bone override
                "mHead",          // unset (0,0,0) on non-zero default bone: must be ignored
                "mChest",         // out-of-range (>3m): must be ignored
                "mTorso",         // NaN: must be ignored
            ),
            bindShape = idMat,
            inverseBind = List(6) { idMat },
            altInverseBind = listOf(
                matWithTrans(0f, 0f, 0.5f),
                matWithTrans(0.1f, 0.2f, 0.3f),
                matWithTrans(0.055f, 0.0f, -0.025f),
                matWithTrans(0f, 0f, 0f),
                matWithTrans(0f, 0f, 12.0f),
                matWithTrans(Float.NaN, 0f, 0f),
            ),
            pelvisOffset = 0f,
        )

        val overrides = AvatarRig.extractJointPositionOverrides(skin)
        assertEquals(setOf("mFaceJaw"), overrides.keys)
        val jawOverride = overrides.getValue("mFaceJaw")
        assertEquals(0.055f, jawOverride.x, 1e-5f)
        assertEquals(0.0f, jawOverride.y, 1e-5f)
        assertEquals(-0.025f, jawOverride.z, 1e-5f)

        val basePose = AvatarRig.computePose(avatarScaleZ = AvatarRig.REST_HEIGHT, motion = AvatarMotionPose.STAND)
        val overriddenPose = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            jointPosOverrides = overrides,
        )
        val delta = (overriddenPose.jointPosition("mFaceJaw") - basePose.jointPosition("mFaceJaw")).length()
        assertTrue("Expected mFaceJaw world position to shift with override (delta=$delta)", delta > 0.01f)
        // Unaffected bones remain identical.
        val chestDelta = (overriddenPose.jointPosition("mChest") - basePose.jointPosition("mChest")).length()
        assertEquals(0f, chestDelta, 1e-5f)
    }

    @Test
    fun bentoFaceJointCompactionReducesToMaxBonesAndMatchesCpuSkinning() {
        val totalJoints = 90
        val jointNames = List(totalJoints) { idx ->
            AvatarRig.JOINTS[idx % AvatarRig.JOINTS.size].name
        }
        val idMat = FloatArray(16).apply { this[0] = 1f; this[5] = 1f; this[10] = 1f; this[15] = 1f }
        val skin = LlMesh.MeshSkin(
            jointNames = jointNames,
            bindShape = idMat,
            inverseBind = List(totalJoints) { idMat },
            altInverseBind = emptyList(),
            pelvisOffset = 0f,
        )

        // Face 0 references 28 distinct joints spread across the 90-joint Bento rig.
        val vCount = 28
        val pos = FloatArray(vCount * 3) { i -> (i % 3) * 0.1f + (i / 3) * 0.02f }
        val nrm = FloatArray(vCount * 3) { i -> if (i % 3 == 2) 1f else 0f }
        val uvs = FloatArray(vCount * 2) { 0.5f }
        val indices = IntArray(vCount) { it }
        val joints = IntArray(vCount * 4)
        val weights = FloatArray(vCount * 4)
        for (v in 0 until vCount) {
            val j0 = (v * 3) % totalJoints
            val j1 = ((v * 3) + 1) % totalJoints
            joints[v * 4] = j0
            joints[v * 4 + 1] = j1
            weights[v * 4] = 0.65f
            weights[v * 4 + 1] = 0.35f
        }
        val face = MeshFace(0, pos, nrm, uvs, indices, joints, weights)

        val compacted = MeshSkinner.compactFaceJoints(face, totalJoints, maxBones = 56)
        assertNotNull("28-bone face in 90-joint Bento rig must compact <= 56", compacted)
        val comp = compacted!!
        assertTrue("Active joint count must be <= 56", comp.activeJointIndices.size <= 56)
        assertTrue("Active joint count must be >= 28", comp.activeJointIndices.size >= 28)

        val pose = AvatarRig.computePose(1.8f, 0f, AvatarMotionPose.WALK, 0.35f)
        val fullPalette = MeshSkinner.palette(skin, pose)
        val cpuSkinned = MeshSkinner.skinFace(face, skin, pose, fullPalette)
        val flatCompacted = MeshSkinner.flattenCompactedPalette(fullPalette, comp.activeJointIndices)

        val remappedJoints = comp.face.skinJoints!!
        val remappedWeights = comp.face.skinWeights!!
        for (v in 0 until vCount) {
            val px = pos[v * 3]; val py = pos[v * 3 + 1]; val pz = pos[v * 3 + 2]
            var sx = 0f; var sy = 0f; var sz = 0f
            for (k in 0 until 4) {
                val w = remappedWeights[v * 4 + k]
                if (w <= 0f) continue
                val b = remappedJoints[v * 4 + k]
                assertTrue("Remapped joint $b out of compacted palette", b in comp.activeJointIndices.indices)
                val o = b * 16
                sx += w * (flatCompacted[o] * px + flatCompacted[o + 4] * py + flatCompacted[o + 8] * pz + flatCompacted[o + 12])
                sy += w * (flatCompacted[o + 1] * px + flatCompacted[o + 5] * py + flatCompacted[o + 9] * pz + flatCompacted[o + 13])
                sz += w * (flatCompacted[o + 2] * px + flatCompacted[o + 6] * py + flatCompacted[o + 10] * pz + flatCompacted[o + 14])
            }
            assertEquals("vertex $v X parity", cpuSkinned.positions[v * 3], sx, 1e-4f)
            assertEquals("vertex $v Y parity", cpuSkinned.positions[v * 3 + 1], sy, 1e-4f)
            assertEquals("vertex $v Z parity", cpuSkinned.positions[v * 3 + 2], sz, 1e-4f)
        }

        // Face referencing 60 distinct joints exceeds ES 3.0 cap (56) -> returns null for per-face CPU fallback.
        val wideJoints = IntArray(60 * 4) { idx -> if (idx % 4 == 0) idx / 4 else 0 }
        val wideWeights = FloatArray(60 * 4) { idx -> if (idx % 4 == 0) 1f else 0f }
        val wideFace = MeshFace(
            faceIndex = 1,
            positions = FloatArray(60 * 3),
            normals = FloatArray(60 * 3) { i -> if (i % 3 == 2) 1f else 0f },
            uvs = FloatArray(60 * 2),
            indices = IntArray(60) { it },
            skinJoints = wideJoints,
            skinWeights = wideWeights,
        )
        assertNull("60-bone face must return null when maxBones = 56", MeshSkinner.compactFaceJoints(wideFace, totalJoints, maxBones = 56))
        assertNotNull("60-bone face must compact when maxBones = 64", MeshSkinner.compactFaceJoints(wideFace, totalJoints, maxBones = 64))
    }

    @Test
    fun avatarBodyMeshFacesCompactForGlesEs3AndEs2AndMatchCpuSkinning() {
        val skin = AvatarBodyMesh.SKIN
        val pose = AvatarRig.computePose(1.8f, 0f, AvatarMotionPose.WALK, 0.45f)
        val fullPalette = MeshSkinner.palette(skin, pose)
        val cpuFaces = AvatarBodyMesh.skinFor(pose)

        for (limit in listOf(56, 24)) {
            for (fIdx in AvatarBodyMesh.FACES.indices) {
                val raw = AvatarBodyMesh.FACES[fIdx]
                val compacted = MeshSkinner.compactFaceJoints(raw, skin.jointNames.size, maxBones = limit)
                assertNotNull("AvatarBodyMesh face $fIdx must compact for maxBones=$limit", compacted)
                val comp = compacted!!
                assertTrue(comp.activeJointIndices.size <= limit)
                val flat = MeshSkinner.flattenCompactedPalette(fullPalette, comp.activeJointIndices)
                val remappedJoints = comp.face.skinJoints!!
                val remappedWeights = comp.face.skinWeights!!
                val cpu = cpuFaces[fIdx]
                for (v in 0 until raw.vertexCount) {
                    val px = raw.positions[v * 3]; val py = raw.positions[v * 3 + 1]; val pz = raw.positions[v * 3 + 2]
                    var sx = 0f; var sy = 0f; var sz = 0f
                    for (k in 0 until 4) {
                        val w = remappedWeights[v * 4 + k]
                        if (w <= 0f) continue
                        val o = remappedJoints[v * 4 + k] * 16
                        sx += w * (flat[o] * px + flat[o + 4] * py + flat[o + 8] * pz + flat[o + 12])
                        sy += w * (flat[o + 1] * px + flat[o + 5] * py + flat[o + 9] * pz + flat[o + 13])
                        sz += w * (flat[o + 2] * px + flat[o + 6] * py + flat[o + 10] * pz + flat[o + 14])
                    }
                    assertEquals("face $fIdx v$v X", cpu.positions[v * 3], sx, 1e-4f)
                    assertEquals("face $fIdx v$v Y", cpu.positions[v * 3 + 1], sy, 1e-4f)
                    assertEquals("face $fIdx v$v Z", cpu.positions[v * 3 + 2], sz, 1e-4f)
                }
            }
        }
    }

    @Test
    fun fiveAvatarSixtyBoneCompactedPaletteUpdateReusesScratchBuffers() {
        val jointNames = List(60) { idx -> AvatarRig.JOINTS[idx % AvatarRig.JOINTS.size].name }
        val idMat = FloatArray(16).apply { this[0] = 1f; this[5] = 1f; this[10] = 1f; this[15] = 1f }
        val skin = LlMesh.MeshSkin(jointNames, idMat, List(60) { idMat }, emptyList(), 0f)
        val activeJoints = IntArray(32) { it * 2 % 60 }
        val scratchPerAvatar = Array(5) { FloatArray(activeJoints.size * 16) }
        val poses = Array(5) { idx -> AvatarRig.computePose(1.75f + idx * 0.02f, 0f, AvatarMotionPose.WALK, idx * 0.1f) }

        // Warmup + verify scratch array identity is preserved (zero steady-state array allocations).
        repeat(20) {
            for (a in 0 until 5) {
                val pal = MeshSkinner.palette(skin, poses[a])
                val out = MeshSkinner.flattenCompactedPalette(pal, activeJoints, scratchPerAvatar[a])
                assertSame("flattenCompactedPalette must reuse provided scratch array", scratchPerAvatar[a], out)
            }
        }
    }

    @Test
    fun paletteIntoMatchesPaletteAcrossStandardFittedAliasedUnknownAndMalformedSkins() {
        val restPose = AvatarRig.computePose(AvatarRig.REST_HEIGHT)
        val walkPose = AvatarRig.computePose(1.85f, 0f, AvatarMotionPose.WALK, 0.35f)
        val sitPose = AvatarRig.computePose(1.62f, 0f, AvatarMotionPose.SIT, 0.1f)
        val poses = listOf(restPose, walkPose, sitPose)

        fun diagScale4(s: Float) = floatArrayOf(
            s, 0f, 0f, 0f,
            0f, s, 0f, 0f,
            0f, 0f, s, 0f,
            0f, 0f, 0f, 1f,
        )

        fun scaledFittedIbm(world: FloatArray, scale: Vec3, unit: Float): FloatArray {
            val tx = world[12]; val ty = world[13]; val tz = world[14]
            val ix = unit / scale.x; val iy = unit / scale.y; val iz = unit / scale.z
            return floatArrayOf(
                ix, 0f, 0f, 0f,
                0f, iy, 0f, 0f,
                0f, 0f, iz, 0f,
                -tx * ix, -ty * iy, -tz * iz, 1f,
            )
        }

        fun scaledUnitIbm(world: FloatArray, unit: Float): FloatArray {
            val tx = world[12]; val ty = world[13]; val tz = world[14]
            return floatArrayOf(
                unit, 0f, 0f, 0f,
                0f, unit, 0f, 0f,
                0f, 0f, unit, 0f,
                -tx * unit, -ty * unit, -tz * unit, 1f,
            )
        }

        val chestDef = AvatarRig.JOINTS[AvatarRig.JOINT_INDEX.getValue("CHEST")]
        val pecDef = AvatarRig.JOINTS[AvatarRig.JOINT_INDEX.getValue("LEFT_PEC")]
        val upperBackDef = AvatarRig.JOINTS[AvatarRig.JOINT_INDEX.getValue("UPPER_BACK")]

        val mPelvisWorld = restPose.jointMatrix("mPelvis")!!
        val mChestWorld = restPose.jointMatrix("mChest")!!
        val chestWorld = restPose.jointMatrix("CHEST")!!
        val pecWorld = restPose.jointMatrix("LEFT_PEC")!!
        val upperBackWorld = restPose.jointMatrix("UPPER_BACK")!!

        val standardSkin = LlMesh.MeshSkin(
            jointNames = listOf("mPelvis", "mChest", "mHead"),
            bindShape = diagScale4(1f),
            inverseBind = listOf(
                scaledUnitIbm(mPelvisWorld, 1f),
                scaledUnitIbm(mChestWorld, 1f),
                scaledUnitIbm(restPose.jointMatrix("mHead")!!, 1f),
            ),
            altInverseBind = null,
            pelvisOffset = 0.08f,
        )

        val fittedAndAliasedSkin = LlMesh.MeshSkin(
            jointNames = listOf("mChest", "CHEST", "LEFT_PEC", "BACK"),
            bindShape = diagScale4(100f),
            inverseBind = listOf(
                scaledUnitIbm(mChestWorld, 0.01f),
                scaledFittedIbm(chestWorld, chestDef.scale, 0.01f),
                scaledFittedIbm(pecWorld, pecDef.scale, 0.01f),
                scaledFittedIbm(upperBackWorld, upperBackDef.scale, 0.01f),
            ),
            altInverseBind = emptyList(),
            pelvisOffset = -0.05f,
        )

        val unknownAndNonFiniteOffsetSkin = LlMesh.MeshSkin(
            jointNames = listOf("mPelvis", "CustomTailRoot", "UnknownWingTip", "BACK"),
            bindShape = diagScale4(1f),
            inverseBind = listOf(
                scaledUnitIbm(mPelvisWorld, 1f),
                scaledUnitIbm(mChestWorld, 1f),
                scaledUnitIbm(pecWorld, 1f),
                scaledFittedIbm(upperBackWorld, upperBackDef.scale, 1f),
            ),
            altInverseBind = null,
            pelvisOffset = Float.NaN,
        )

        val malformedRow3Bind = diagScale4(1f).also {
            it[3] = 0.25f; it[7] = -0.5f; it[11] = 0.1f; it[15] = 0.2f
        }
        val malformedSkin = LlMesh.MeshSkin(
            jointNames = listOf("mChest", "CHEST", "CustomBone"),
            bindShape = malformedRow3Bind,
            inverseBind = listOf(
                scaledUnitIbm(mChestWorld, 1f).also { it[3] = 0.3f; it[15] = 2f },
                scaledFittedIbm(chestWorld, chestDef.scale, 1f).also { it[7] = -0.4f },
                scaledUnitIbm(mPelvisWorld, 1f).also { it[11] = 0.7f; it[15] = 0f },
            ),
            altInverseBind = null,
            pelvisOffset = Float.POSITIVE_INFINITY,
        )

        val skins = listOf(
            "standard" to standardSkin,
            "fitted+aliased" to fittedAndAliasedSkin,
            "unknown+NaN" to unknownAndNonFiniteOffsetSkin,
            "malformed+Inf" to malformedSkin,
        )

        for ((label, skin) in skins) {
            val reusable = FloatArray(skin.jointNames.size * 16)
            val active = IntArray(skin.jointNames.size) { skin.jointNames.size - 1 - it }
            for ((pIdx, pose) in poses.withIndex()) {
                val expected = MeshSkinner.palette(skin, pose)
                val flat = MeshSkinner.paletteInto(skin, pose, reusable)
                assertSame("$label pose $pIdx must reuse outFlat", reusable, flat)
                for (j in expected.indices) {
                    val m = expected[j]
                    val base = j * 16
                    for (k in 0 until 16) {
                        assertEquals("$label pose $pIdx joint $j elem $k", m[k], flat[base + k], 1e-5f)
                    }
                    assertEquals("$label pose $pIdx joint $j row3[0]", 0f, flat[base + 3], 1e-6f)
                    assertEquals("$label pose $pIdx joint $j row3[1]", 0f, flat[base + 7], 1e-6f)
                    assertEquals("$label pose $pIdx joint $j row3[2]", 0f, flat[base + 11], 1e-6f)
                    assertEquals("$label pose $pIdx joint $j row3[3]", 1f, flat[base + 15], 1e-6f)
                }

                // Verify flat-buffer flattenCompactedPalette matches Array<FloatArray> overload.
                val compactedRef = MeshSkinner.flattenCompactedPalette(expected, active)
                val compactedFlat = MeshSkinner.flattenCompactedPalette(flat, active)
                assertEquals(compactedRef.size, compactedFlat.size)
                for (k in compactedRef.indices) {
                    assertEquals("$label pose $pIdx compacted[$k]", compactedRef[k], compactedFlat[k], 1e-5f)
                }
            }
        }
    }

    @Test
    fun paletteIntoReusesScratchBufferAndCachesPreparedSkinOnce() {
        val jointNames = listOf("mPelvis", "mTorso", "CHEST", "BACK", "UnknownCustomJoint")
        val idMat = FloatArray(16).apply { this[0] = 1f; this[5] = 1f; this[10] = 1f; this[15] = 1f }
        val skin = LlMesh.MeshSkin(jointNames, idMat, List(jointNames.size) { idMat }, null, 0.02f)
        val poseA = AvatarRig.computePose(1.75f, 0f, AvatarMotionPose.STAND, 0f)
        val poseB = AvatarRig.computePose(1.90f, 0f, AvatarMotionPose.WALK, 0.5f)

        // Null or undersized outFlat allocates a fresh buffer of size jointCount * 16.
        val fromNull = MeshSkinner.paletteInto(skin, poseA, null)
        assertEquals(jointNames.size * 16, fromNull.size)

        val tooSmall = FloatArray(jointNames.size * 16 - 1)
        val fromSmall = MeshSkinner.paletteInto(skin, poseA, tooSmall)
        assertNotSame("Undersized outFlat must allocate a new buffer", tooSmall, fromSmall)
        assertEquals(jointNames.size * 16, fromSmall.size)

        // PreparedSkin is computed once and cached on LlMesh.MeshSkin.
        val preparedFirst = skin.prepared
        assertEquals(-1, preparedFirst.jointIndices[4])

        // Reusing an adequately sized buffer preserves identity across frames and poses.
        val reusable = FloatArray(jointNames.size * 16)
        repeat(10) { frame ->
            val pose = if (frame % 2 == 0) poseA else poseB
            val out = MeshSkinner.paletteInto(skin, pose, reusable)
            assertSame("paletteInto must reuse provided outFlat across frames", reusable, out)
            assertSame("PreparedSkin must be cached once per MeshSkin", preparedFirst, skin.prepared)
        }

        // Flat flattenCompactedPalette reuses provided scratch buffer when large enough.
        val active = intArrayOf(0, 2, 4)
        val compactScratch = FloatArray(active.size * 16)
        val compactedOut = MeshSkinner.flattenCompactedPalette(reusable, active, compactScratch)
        assertSame("Flat flattenCompactedPalette must reuse provided scratch buffer", compactScratch, compactedOut)
    }

    @Test
    fun avatarRigAppliesHeightScaleAndUnifiesHoverWithoutDoubleCounting() {
        val neutralBytes = ByteArray(VisualParams.STANDARD_PARAM_COUNT) { 128.toByte() }
        val tallBytes = neutralBytes.copyOf().apply { this[VisualParams.IDX_HEIGHT] = 255.toByte() }
        val shortBytes = neutralBytes.copyOf().apply { this[VisualParams.IDX_HEIGHT] = 0.toByte() }

        val basePose = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0f)
        val neutralMorph = VisualParams.decode(neutralBytes)
        val neutralHeightPose = AvatarRig.computePose(
            avatarScaleZ = 1.80f,
            hoverZ = 0f,
            shapeMorph = AvatarShapeMorph(heightScale = neutralMorph.heightScale),
        )
        val neutralPose = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0f, shapeMorph = neutralMorph)
        val tallPose = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0f, shapeMorph = VisualParams.decode(tallBytes))
        val shortPose = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0f, shapeMorph = VisualParams.decode(shortBytes))

        fun headToAnkle(pose: AvatarPose): Float =
            pose.jointPosition("mHead").z - pose.jointPosition("mAnkleLeft").z

        assertEquals(1.0f, neutralMorph.heightScale, 1e-5f)
        assertEquals(headToAnkle(basePose), headToAnkle(neutralHeightPose), 1e-4f)
        assertTrue("Tall IDX_HEIGHT must scale rig taller", headToAnkle(tallPose) > headToAnkle(neutralPose) * 1.15f)
        assertTrue("Short IDX_HEIGHT must scale rig shorter", headToAnkle(shortPose) < headToAnkle(neutralPose) * 0.85f)

        // Extreme or non-finite heightScale values stay bounded within 0.6..4.0m.
        val maxClamped = AvatarRig.computePose(avatarScaleZ = 1.80f, shapeMorph = AvatarShapeMorph(heightScale = 100f))
        val minClamped = AvatarRig.computePose(avatarScaleZ = 1.80f, shapeMorph = AvatarShapeMorph(heightScale = 0.01f))
        val nanHeight = AvatarRig.computePose(avatarScaleZ = 1.80f, shapeMorph = AvatarShapeMorph(heightScale = Float.NaN))
        val exactMax = AvatarRig.computePose(avatarScaleZ = 4.0f)
        val exactMin = AvatarRig.computePose(avatarScaleZ = 0.6f)
        assertEquals(headToAnkle(exactMax), headToAnkle(maxClamped), 1e-4f)
        assertEquals(headToAnkle(exactMin), headToAnkle(minClamped), 1e-4f)
        assertEquals(headToAnkle(basePose), headToAnkle(nanHeight), 1e-4f)

        // Unified hover: when both hoverZ and extraHoverZ are non-zero, hoverZ wins once (never summed).
        val basePelvisZ = basePose.jointPosition("mPelvis").z
        val bothHoverPose = AvatarRig.computePose(
            avatarScaleZ = 1.80f,
            hoverZ = 0.30f,
            shapeMorph = AvatarShapeMorph(extraHoverZ = 0.30f),
        )
        assertEquals(0.30f, bothHoverPose.jointPosition("mPelvis").z - basePelvisZ, 1e-4f)

        // When hoverZ is zero or non-finite, fall back to shapeMorph.extraHoverZ.
        val fallbackZeroPose = AvatarRig.computePose(
            avatarScaleZ = 1.80f,
            hoverZ = 0f,
            shapeMorph = AvatarShapeMorph(extraHoverZ = 0.45f),
        )
        assertEquals(0.45f, fallbackZeroPose.jointPosition("mPelvis").z - basePelvisZ, 1e-4f)

        val fallbackNanPose = AvatarRig.computePose(
            avatarScaleZ = 1.80f,
            hoverZ = Float.NaN,
            shapeMorph = AvatarShapeMorph(extraHoverZ = -0.40f),
        )
        assertEquals(-0.40f, fallbackNanPose.jointPosition("mPelvis").z - basePelvisZ, 1e-4f)

        // Hover is clamped to [-2.0, +2.0] meters.
        val clampedHighHover = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 5.0f)
        val clampedLowHover = AvatarRig.computePose(avatarScaleZ = 1.80f, hoverZ = 0f, shapeMorph = AvatarShapeMorph(extraHoverZ = -5.0f))
        assertEquals(2.0f, clampedHighHover.jointPosition("mPelvis").z - basePelvisZ, 1e-4f)
        assertEquals(-2.0f, clampedLowHover.jointPosition("mPelvis").z - basePelvisZ, 1e-4f)
    }

    private suspend fun <T> eventually(timeoutMs: Long = 5_000L, f: () -> T?): T {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            f()?.let { return it }
            delay(20)
        }
        throw AssertionError("Condition not met within ${timeoutMs}ms")
    }

    @Test
    fun setLocalHoverHeightEncodesFullTwoMeterRangeAndPreservesShortVisualParams(): Unit = runBlocking {
        FakeSim().use { sim ->
            val fakeHttp = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                    HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
            }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val session = ViewerSession(fakeHttp, scope)
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 77,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "http://sim.test/seed",
                    firstName = "Hover",
                    lastName = "Tester",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    inventorySkeleton = emptyList(),
                    mfaHash = null,
                    raw = emptyMap(),
                )
                session.connect(login)
                eventually { sim.received.firstOrNull { it == Msg.CompleteAgentMovement } }

                // Seed a legacy 218-byte visualParams payload with sentinel values.
                val legacyParams = ByteArray(218) { 128.toByte() }.apply {
                    this[VisualParams.IDX_HEIGHT] = 200.toByte()
                    this[VisualParams.IDX_BREAST_SIZE] = 220.toByte()
                    this[217] = 77.toByte()
                }
                session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = legacyParams,
                    appearanceVersion = 1,
                    cofVersion = 1,
                    hoverHeight = Vec3.ZERO,
                )

                fun extractVisualParams(body: ByteArray): ByteArray {
                    val r = WireReader(body)
                    r.uuid() // agentId
                    r.uuid() // sessionId
                    r.u32() // serialNum
                    r.vec3() // size
                    val wearableCount = r.u8()
                    repeat(wearableCount) { r.uuid(); r.u8() }
                    val teLen = r.u16()
                    r.bytes(teLen)
                    val vpCount = r.u8()
                    return r.bytes(vpCount)
                }

                val beforeCount = sim.receivedPackets.count { it.first == Msg.AgentSetAppearance }
                session.setLocalHoverHeight(0.5f, syncToGrid = true)
                val plusHalfBody = eventually {
                    sim.receivedPackets.filter { it.first == Msg.AgentSetAppearance }.getOrNull(beforeCount)?.second
                }
                val plusHalfVp = extractVisualParams(plusHalfBody)
                assertEquals(VisualParams.STANDARD_PARAM_COUNT, plusHalfVp.size)
                assertEquals(159, plusHalfVp[VisualParams.IDX_HOVER].toInt() and 0xFF)
                assertEquals(0.5f, VisualParams.decode(plusHalfVp).extraHoverZ, 0.01f)
                // Existing bytes from the short 218-byte payload must be preserved.
                assertEquals(200, plusHalfVp[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
                assertEquals(220, plusHalfVp[VisualParams.IDX_BREAST_SIZE].toInt() and 0xFF)
                assertEquals(77, plusHalfVp[217].toInt() and 0xFF)

                session.setLocalHoverHeight(-0.5f, syncToGrid = true)
                val minusHalfBody = eventually {
                    sim.receivedPackets.filter { it.first == Msg.AgentSetAppearance }.getOrNull(beforeCount + 1)?.second
                }
                val minusHalfVp = extractVisualParams(minusHalfBody)
                assertEquals(96, minusHalfVp[VisualParams.IDX_HOVER].toInt() and 0xFF)
                assertEquals(-0.5f, VisualParams.decode(minusHalfVp).extraHoverZ, 0.01f)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
