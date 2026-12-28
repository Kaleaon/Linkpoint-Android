package app.linkpoint.core

import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.TextureEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class AvatarBakedTextureSentinelTest {
    private val avatarId = UUID.randomUUID()
    private val realBake = UUID.randomUUID()

    @Test
    fun `all BoM references remain unresolved when neither state nor object contains an actual bake`() {
        for (channel in AvatarTextureSlots.BOM_CHANNELS) {
            val raw = entry(channel.sentinelUuid, channel.bakedSlot to channel.sentinelUuid)
            val state = AvatarAppearanceState(avatarId, textures = raw, authoritativeTexturesReceived = true)
            assertNull(AvatarAppearanceResolver.bakedTextureFor(channel.bakedSlot, state, raw))
            val resolved = AvatarAppearanceResolver.resolveTexture(channel.sentinelUuid, state, raw)
            assertTrue(resolved.isBom)
            assertFalse(resolved.isInvisible)
            assertEquals(channel.bakedSlot, resolved.bomSlot)
            assertNull(resolved.textureId)

            // The same packet can arrive before AvatarAppearance as avatar ObjectUpdate textures.
            assertNull(AvatarAppearanceResolver.resolveTexture(channel.sentinelUuid, null, raw).textureId)
            assertNull(
                AvatarAppearanceResolver.resolveTexture(channel.sentinelUuid, null, null) { channel.sentinelUuid }.textureId,
            )
        }
    }

    @Test
    fun `sentinel baked and fallback slots do not mask the next real legacy layer`() {
        val raw = entry(
            FaceAppearance.NULL_ID,
            AvatarTextureSlots.UPPER_BAKED to AvatarTextureSlots.BOM_UPPER,
            AvatarTextureSlots.UPPER_SHIRT to AvatarTextureSlots.BOM_HEAD,
            AvatarTextureSlots.UPPER_BODYPAINT to realBake,
        )
        val state = AvatarAppearanceState(avatarId, textures = raw, authoritativeTexturesReceived = true)
        assertEquals(realBake, AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.BOM_UPPER, state, null).textureId)
        assertEquals(realBake, AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.BOM_UPPER, null, raw).textureId)
    }

    @Test
    fun `an unresolved self preview falls through but real and invisible overrides keep precedence`() {
        val raw = entry(FaceAppearance.NULL_ID, AvatarTextureSlots.HEAD_BAKED to realBake)
        val state = AvatarAppearanceState(avatarId, textures = raw)
        val slot = AvatarTextureSlots.HEAD_BAKED
        assertEquals(realBake, AvatarAppearanceResolver.bakedTextureFor(slot, state, null) { AvatarTextureSlots.BOM_HEAD })
        assertEquals(realBake, AvatarAppearanceResolver.bakedTextureFor(slot, state, null) { FaceAppearance.BLANK_ID })
        val localBake = UUID.randomUUID()
        assertEquals(localBake, AvatarAppearanceResolver.bakedTextureFor(slot, state, null) { localBake })
        val invisible = AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.BOM_HEAD, state, null) {
            AvatarTextureSlots.IMG_INVISIBLE
        }
        assertTrue(invisible.isInvisible)
        assertNull(invisible.textureId)
    }

    @Test
    fun `authoritative unresolved slot does not resurrect stale object appearance`() {
        val raw = entry(FaceAppearance.NULL_ID, AvatarTextureSlots.HEAD_BAKED to AvatarTextureSlots.BOM_HEAD)
        val objectTe = entry(FaceAppearance.NULL_ID, AvatarTextureSlots.HEAD_BAKED to realBake)
        val state = AvatarAppearanceState(avatarId, textures = raw)
        assertEquals(realBake, AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.BOM_HEAD, state, objectTe).textureId)
        val authoritative = state.copy(authoritativeTexturesReceived = true)
        assertNull(AvatarAppearanceResolver.resolveTexture(AvatarTextureSlots.BOM_HEAD, authoritative, objectTe).textureId)
    }

    @Test
    fun `non-authoritative concrete update replaces unresolved BoM references without losing known textures`() {
        val slot = AvatarTextureSlots.HEAD_BAKED
        val raw = entry(AvatarTextureSlots.BOM_UPPER, slot to AvatarTextureSlots.BOM_HEAD)
        val real = entry(realBake, slot to realBake)
        val updated = AvatarAppearanceResolver.mergeTextureEntries(raw, real, authoritative = false)!!
        assertEquals(realBake, updated.default.textureId)
        assertEquals(realBake, updated.face(slot).textureId)
        val preserved = AvatarAppearanceResolver.mergeTextureEntries(updated, raw, authoritative = false)!!
        assertEquals(realBake, preserved.default.textureId)
        assertEquals(realBake, preserved.face(slot).textureId)
    }

    private fun entry(default: UUID, vararg faces: Pair<Int, UUID>): TextureEntry = TextureEntry(
        face(default),
        faces.associate { (slot, id) -> slot to face(id) },
    )

    private fun face(id: UUID) = FaceAppearance(id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)
}
