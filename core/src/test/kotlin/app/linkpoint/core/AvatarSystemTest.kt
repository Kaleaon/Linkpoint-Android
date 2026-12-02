package app.linkpoint.core

import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.mock.Wire
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.*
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

        // Direct IMG_INVISIBLE on an attachment alpha-cut face.
        val resolvedCut = AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.IMG_INVISIBLE, state, null)
        assertFalse(resolvedCut.isBom)
        assertTrue(resolvedCut.isInvisible)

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
}
