package app.linkpoint.core

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryParser
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildAndTaskInventoryTest {
    @Test
    fun textureEntrySerializeRoundTripsDefaultAndPerFaceOverrides() {
        val texDefault = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val texFace2 = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val defFace = FaceAppearance(
            textureId = texDefault,
            color = floatArrayOf(0.8f, 0.5f, 0.2f, 1.0f),
            repeatU = 2.5f,
            repeatV = 1.25f,
            glow = 0.2f,
            offsetU = 0.1f,
            offsetV = -0.25f,
            rotation = 0.5f,
            fullbright = false,
        )
        val face2 = FaceAppearance(
            textureId = texFace2,
            color = floatArrayOf(0.2f, 0.9f, 0.4f, 0.7f),
            repeatU = 4.0f,
            repeatV = 3.0f,
            glow = 0.75f,
            offsetU = -0.5f,
            offsetV = 0.5f,
            rotation = 1.5f,
            fullbright = true,
        )
        val te = TextureEntry(defFace, mapOf(2 to face2))
        val encoded = te.serialize()
        val parsed = TextureEntry.parse(encoded)
        assertNotNull(parsed)
        parsed!!

        assertEquals(texDefault, parsed.default.textureId)
        assertEquals(2.5f, parsed.default.repeatU, 1e-4f)
        assertEquals(1.25f, parsed.default.repeatV, 1e-4f)
        assertEquals(0.2f, parsed.default.glow, 0.01f)
        assertEquals(0.1f, parsed.default.offsetU, 1e-3f)
        assertEquals(-0.25f, parsed.default.offsetV, 1e-3f)
        assertFalse(parsed.default.fullbright)

        val parsedFace2 = parsed.face(2)
        assertEquals(texFace2, parsedFace2.textureId)
        assertEquals(4.0f, parsedFace2.repeatU, 1e-4f)
        assertEquals(3.0f, parsedFace2.repeatV, 1e-4f)
        assertEquals(0.75f, parsedFace2.glow, 0.01f)
        assertEquals(-0.5f, parsedFace2.offsetU, 1e-3f)
        assertEquals(0.5f, parsedFace2.offsetV, 1e-3f)
        assertTrue(parsedFace2.fullbright)
        assertEquals(0.2f, parsedFace2.color[0], 0.01f)
        assertEquals(0.9f, parsedFace2.color[1], 0.01f)
        assertEquals(0.4f, parsedFace2.color[2], 0.01f)
        assertEquals(0.7f, parsedFace2.color[3], 0.01f)
    }

    @Test
    fun textureEntrySerializeRoundTripsHighBakedFaceIndices40To44() {
        val defaultFace = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val highFaceTextures = mapOf(
            40 to UUID.fromString("40404040-0000-0000-0000-000000000040"),
            41 to UUID.fromString("41414141-0000-0000-0000-000000000041"),
            42 to UUID.fromString("42424242-0000-0000-0000-000000000042"),
            43 to UUID.fromString("43434343-0000-0000-0000-000000000043"),
            44 to UUID.fromString("44444444-0000-0000-0000-000000000044"),
            62 to UUID.fromString("62626262-0000-0000-0000-000000000062"),
        )
        val te = TextureEntry(
            defaultFace,
            highFaceTextures.mapValues { (_, texId) ->
                FaceAppearance(
                    textureId = texId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                )
            },
        )
        val encoded = te.serialize()
        val parsed = TextureEntry.parse(encoded)
        assertNotNull(parsed)
        parsed!!

        assertEquals(FaceAppearance.BLANK_ID, parsed.default.textureId)
        assertEquals(highFaceTextures.keys, parsed.explicitFaces)
        for ((faceIdx, expectedTex) in highFaceTextures) {
            assertEquals("Round-trip mismatch for face $faceIdx", expectedTex, parsed.face(faceIdx).textureId)
        }
    }

    @Test
    fun taskInventoryParserParsesScriptsNotecardsAndPermissions() {
        val scriptId = UUID.fromString("12345678-1234-1234-1234-1234567890ab")
        val noteId = UUID.fromString("abcdef01-2345-6789-abcd-ef0123456789")
        val assetId = UUID.fromString("99999999-8888-7777-6666-555555555555")
        val raw = """
            inv_object	0
            {
            	obj_id	00000000-0000-0000-0000-000000000001
            }
            inv_item	0
            {
            	item_id	$noteId
            	parent_id	00000000-0000-0000-0000-000000000001
            	type	notecard
            	inv_type	notecard
            	flags	00000000
            	name	Welcome Guide|
            	desc	Read me first|
            	asset_id	$assetId
            	owner_mask	7fffffff
            	next_mask	00008000
            }
            inv_item	0
            {
            	item_id	$scriptId
            	parent_id	00000000-0000-0000-0000-000000000001
            	type	lsltext
            	inv_type	lsl
            	flags	00000001
            	name	Alpha Script|
            	desc	Auto spin|
            	asset_id	00000000-0000-0000-0000-000000000000
            	owner_mask	7fffffff
            	next_mask	0000c000
            }
        """.trimIndent()

        val items = TaskInventoryParser.parse(raw)
        assertEquals(2, items.size)
        // Scripts sort ahead of non-scripts
        assertTrue(items[0].isScript)
        assertEquals("Alpha Script", items[0].name)
        assertEquals(10, items[0].assetType)
        assertEquals(null, items[0].assetId)
        assertEquals(0x0000c000L, items[0].nextOwnerMask)

        assertTrue(items[1].isNotecard)
        assertEquals("Welcome Guide", items[1].name)
        assertEquals("Read me first", items[1].description)
        assertEquals(assetId, items[1].assetId)
    }

    @Test
    fun objectBuildAndTaskInventoryMessagesEncodeAndDecode() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val objId = UUID.randomUUID()
        val itemId = UUID.randomUUID()

        val shapeOut = Messages.objectShape(agentId, sessionId, 42L, PrimParams(pathCurve = 32, profileCurve = 5, profileHollow = 0.5f))
        assertEquals(Msg.ObjectShape, shapeOut.id)
        val sr = WireReader(shapeOut.body)
        assertEquals(agentId, sr.uuid())
        assertEquals(sessionId, sr.uuid())
        assertEquals(1, sr.u8())
        assertEquals(42L, sr.u32())
        assertEquals(32, sr.u8())
        assertEquals(5, sr.u8())

        val flagOut = Messages.objectFlagUpdate(agentId, sessionId, 42L, usePhysics = true, isTemporary = false, isPhantom = true, castShadows = true)
        assertEquals(Msg.ObjectFlagUpdate, flagOut.id)
        val fr = WireReader(flagOut.body)
        fr.uuid(); fr.uuid()
        assertEquals(42L, fr.u32())
        assertTrue(fr.bool())
        assertFalse(fr.bool())
        assertTrue(fr.bool())
        assertTrue(fr.bool())

        val teBytes = TextureEntry(
            FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            emptyMap(),
        ).serialize()
        val imgOut = Messages.objectImage(agentId, sessionId, 42L, teBytes, "https://example.org")
        assertEquals(Msg.ObjectImage, imgOut.id)
        val ir = WireReader(imgOut.body)
        ir.uuid(); ir.uuid()
        assertEquals(1, ir.u8())
        assertEquals(42L, ir.u32())
        assertEquals("https://example.org", ir.str1())
        assertArrayEquals(teBytes, ir.bin2())

        val dupOut = Messages.objectDuplicate(agentId, sessionId, listOf(42L), Vec3(1f, 0f, 0f))
        assertEquals(Msg.ObjectDuplicate, dupOut.id)

        val replyTaskBytes = app.linkpoint.core.net.WireWriter()
            .uuid(objId).s16(7).str1("inv_test.txt").toByteArray()
        val replyTask = Messages.parse(Msg.ReplyTaskInventory, replyTaskBytes) as Incoming.ReplyTaskInventory
        assertEquals(objId, replyTask.taskId)
        assertEquals(7, replyTask.serial)
        assertEquals("inv_test.txt", replyTask.filename)

        val scriptReplyBytes = app.linkpoint.core.net.WireWriter()
            .uuid(objId).uuid(itemId).bool(true).bool(true).toByteArray()
        val scriptReply = Messages.parse(Msg.ScriptRunningReply, scriptReplyBytes) as Incoming.ScriptRunningReply
        assertEquals(objId, scriptReply.objectId)
        assertEquals(itemId, scriptReply.itemId)
        assertTrue(scriptReply.running)
        assertTrue(scriptReply.mono)
    }

    @Test
    fun objectPermissionsAndObjectLinkEncodeWireFormatAccurately() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()

        val permOut = Messages.objectPermissions(
            agentId = agentId,
            sessionId = sessionId,
            localIds = listOf(1042L, 1043L),
            field = ObjectPermissionsLogic.FIELD_NEXT_OWNER,
            set = true,
            mask = ObjectPermissionsLogic.PERM_COPY,
            override = false,
        )
        assertEquals(Msg.ObjectPermissions, permOut.id)
        val pr = WireReader(permOut.body)
        assertEquals(agentId, pr.uuid())
        assertEquals(sessionId, pr.uuid())
        assertFalse(pr.bool()) // Override
        assertEquals(2, pr.u8()) // ObjectData count
        assertEquals(1042L, pr.u32())
        assertEquals(ObjectPermissionsLogic.FIELD_NEXT_OWNER, pr.u8())
        assertEquals(1, pr.u8()) // Set = true
        assertEquals(ObjectPermissionsLogic.PERM_COPY, pr.u32())
        assertEquals(1043L, pr.u32())
        assertEquals(ObjectPermissionsLogic.FIELD_NEXT_OWNER, pr.u8())
        assertEquals(1, pr.u8())
        assertEquals(ObjectPermissionsLogic.PERM_COPY, pr.u32())
        assertEquals(0, pr.remaining)

        val linkOut = Messages.objectLink(agentId, sessionId, listOf(1042L, 1043L, 1044L))
        assertEquals(Msg.ObjectLink, linkOut.id)
        val lr = WireReader(linkOut.body)
        assertEquals(agentId, lr.uuid())
        assertEquals(sessionId, lr.uuid())
        assertEquals(3, lr.u8())
        assertEquals(1042L, lr.u32()) // Root prim first
        assertEquals(1043L, lr.u32())
        assertEquals(1044L, lr.u32())
        assertEquals(0, lr.remaining)

        assertThrows(IllegalArgumentException::class.java) {
            Messages.objectLink(agentId, sessionId, listOf(1042L))
        }
    }

    @Test
    fun rezScriptAndUpdateTaskInventoryEncodeWireFormatAndCapsRequestsUpdateScriptAgent() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        val rezOut = Messages.rezScript(
            agentId = agentId,
            sessionId = sessionId,
            localId = 555L,
            groupId = groupId,
            enabled = true,
            name = "Door Script",
            description = "Opens door",
            creationDate = 1700000000,
        )
        assertEquals(Msg.RezScript, rezOut.id)
        val rr = WireReader(rezOut.body)
        assertEquals(agentId, rr.uuid())
        assertEquals(sessionId, rr.uuid())
        assertEquals(groupId, rr.uuid())
        assertEquals(555L, rr.u32())
        assertEquals(1, rr.u8()) // Enabled
        rr.uuid(); rr.uuid() // ItemID, FolderID
        assertEquals(agentId, rr.uuid()) // CreatorID
        assertEquals(agentId, rr.uuid()) // OwnerID
        assertEquals(groupId, rr.uuid()) // GroupID
        rr.u32(); rr.u32(); rr.u32(); rr.u32(); rr.u32() // Masks
        assertFalse(rr.bool()) // GroupOwned
        rr.uuid() // TransactionID
        assertEquals(10, rr.u8()) // Type = LSL
        assertEquals(10, rr.u8()) // InvType = LSL
        assertEquals(0L, rr.u32()) // Flags
        assertEquals(0, rr.u8()) // SaleType
        assertEquals(0, rr.s32()) // SalePrice
        assertEquals("Door Script", rr.str1())
        assertEquals("Opens door", rr.str1())
        assertEquals(1700000000, rr.s32())
        rr.u32() // CRC
        assertEquals(0, rr.remaining)

        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Welcome Note",
            assetType = 7,
            invType = 7,
            description = "Info",
            assetId = UUID.randomUUID(),
            creationDate = 1700000123,
        )
        val updOut = Messages.updateTaskInventory(agentId, sessionId, 555L, item)
        assertEquals(Msg.UpdateTaskInventory, updOut.id)
        val ur = WireReader(updOut.body)
        assertEquals(agentId, ur.uuid())
        assertEquals(sessionId, ur.uuid())
        assertEquals(555L, ur.u32())
        assertEquals(0, ur.u8()) // Key
        assertEquals(item.id, ur.uuid())
        assertEquals(item.parentId, ur.uuid())
        assertEquals(agentId, ur.uuid())
        assertEquals(agentId, ur.uuid())
        assertEquals(item.groupId, ur.uuid())
        ur.u32(); ur.u32(); ur.u32(); ur.u32(); ur.u32()
        assertFalse(ur.bool())
        assertEquals(item.assetId, ur.uuid())
        assertEquals(7, ur.u8())
        assertEquals(7, ur.u8())
        assertEquals(0L, ur.u32())
        assertEquals(0, ur.u8())
        assertEquals(0, ur.s32())
        assertEquals("Welcome Note", ur.str1())
        assertEquals("Info", ur.str1())
        assertEquals(1700000123, ur.s32())
        ur.u32() // CRC
        assertEquals(0, ur.remaining)

        assertTrue("Caps.WANTED must request UpdateScriptAgent", "UpdateScriptAgent" in Caps.WANTED)
    }

    @Test
    fun objectPermissionsLogicEnforcesOwnerMaskCeilingAndCopyOrTransferRule() {
        val fullOwner = ObjectPermissionsLogic.PERM_ALL
        // Turning off Copy when Transfer is already off must automatically re-enable Transfer.
        val afterDisablingCopy = ObjectPermissionsLogic.sanitizeNextOwnerMask(
            ownerMask = fullOwner,
            desiredNextOwnerMask = ObjectPermissionsLogic.PERM_MODIFY,
            toggledBit = ObjectPermissionsLogic.PERM_COPY,
        )
        assertTrue((afterDisablingCopy and ObjectPermissionsLogic.PERM_TRANSFER) != 0L)
        assertEquals(0L, afterDisablingCopy and ObjectPermissionsLogic.PERM_COPY)
        assertTrue((afterDisablingCopy and ObjectPermissionsLogic.PERM_MODIFY) != 0L)

        // Turning off Transfer when Copy is already off must automatically re-enable Copy.
        val afterDisablingTransfer = ObjectPermissionsLogic.sanitizeNextOwnerMask(
            ownerMask = fullOwner,
            desiredNextOwnerMask = 0L,
            toggledBit = ObjectPermissionsLogic.PERM_TRANSFER,
        )
        assertTrue((afterDisablingTransfer and ObjectPermissionsLogic.PERM_COPY) != 0L)
        assertEquals(0L, afterDisablingTransfer and ObjectPermissionsLogic.PERM_TRANSFER)

        // Next Owner cannot grant Modify or Transfer if ownerMask only has Copy.
        val copyOnlyOwner = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MOVE
        val clamped = ObjectPermissionsLogic.sanitizeNextOwnerMask(
            ownerMask = copyOnlyOwner,
            desiredNextOwnerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_TRANSFER,
            toggledBit = ObjectPermissionsLogic.PERM_COPY,
        )
        assertEquals(0L, clamped and ObjectPermissionsLogic.PERM_MODIFY)
        assertEquals(0L, clamped and ObjectPermissionsLogic.PERM_TRANSFER)
        assertTrue((clamped and ObjectPermissionsLogic.PERM_COPY) != 0L)
    }
}
