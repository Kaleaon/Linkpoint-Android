package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaAuditOutcome
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaTrustPreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RlvaSharedFolderParityAndHardeningTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun decodeChatFromViewer(body: ByteArray): Pair<Int, String> {
        val r = WireReader(body)
        val _ = r.uuid() // AgentID
        val _ = r.uuid() // SessionID
        val message = r.str2()
        val _ = r.u8() // Type
        val channel = r.u32().toInt()
        return channel to message
    }

    private fun decodeRezSingleAttachment(body: ByteArray): Pair<UUID, Int> {
        val r = WireReader(body)
        val _ = r.uuid() // AgentID
        val _ = r.uuid() // SessionID
        val itemId = r.uuid() // ItemID
        val _ = r.uuid() // OwnerID
        val attachmentPt = r.u8()
        return itemId to attachmentPt
    }

    private fun decodeDetachAttachmentIntoInv(body: ByteArray): UUID {
        val r = WireReader(body)
        val _ = r.uuid() // AgentID
        return r.uuid() // ItemID
    }

    @Test
    fun `getstatus and getstatusall honor custom semicolon separators and preserve default slash`() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val chairId = UUID.randomUUID()

        val _ = rlva.processCommand(collarId, "Collar", "@sit=n,unsit=n,fly=n")
        val _ = rlva.processCommand(chairId, "Chair", "@sitground=n")

        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(500, "|sit|unsit")),
            rlva.processCommand(collarId, "Collar", "@getstatus:sit;|=500"),
        )
        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(500, "|sit|sitground|unsit")),
            rlva.processCommand(collarId, "Collar", "@getstatusall:sit;|=500"),
        )
        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(1234, "~fly~sit~sitground~unsit")),
            rlva.processCommand(collarId, "Collar", "@getstatusall:;~=1234"),
        )
        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(500, "/fly/sit/unsit")),
            rlva.processCommand(collarId, "Collar", "@getstatus=500"),
        )
        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(500, "|")),
            rlva.processCommand(collarId, "Collar", "@getstatus:nomatch;|=500"),
        )
    }

    @Test
    fun `non-finite floats in setsphere fartouch and sittp never corrupt state`() {
        val rlva = RlvaEngine(enabled = true)
        val relayId = UUID.randomUUID()

        val _ = rlva.processCommand(relayId, "Relay", "@setsphere:2.0/8.0=n,fartouch:3.0=n,sittp:4.0=n")
        assertEquals(2.0f, rlva.visionSphereState().distMinMeters, 1e-4f)
        assertEquals(8.0f, rlva.visionSphereState().distMaxMeters, 1e-4f)
        assertEquals(3.0f, rlva.maxTouchDistanceMeters())
        assertEquals(4.0f, rlva.maxSitDistanceMeters())

        val _ = rlva.processCommand(
            relayId,
            "Relay",
            "@setsphere:NaN/Infinity=n,fartouch:NaN=n,fartouch:Infinity=n,sittp:Infinity=n,sittp:-Infinity=n",
        )
        val sphere = rlva.visionSphereState()
        assertTrue(sphere.distMinMeters.isFinite())
        assertTrue(sphere.distMaxMeters.isFinite())
        assertEquals(2.0f, sphere.distMinMeters, 1e-4f)
        assertEquals(8.0f, sphere.distMaxMeters, 1e-4f)
        assertEquals(3.0f, rlva.maxTouchDistanceMeters())
        assertEquals(4.0f, rlva.maxSitDistanceMeters())

        // Fresh engine with only NaN/Infinity leaves reach limits null and sphere defaults finite.
        val fresh = RlvaEngine(enabled = true)
        val _ = fresh.processCommand(relayId, "Relay", "@setsphere:NaN/Infinity=n,fartouch:NaN=n,sittp:Infinity=n")
        assertTrue(fresh.visionSphereState().distMinMeters.isFinite())
        assertTrue(fresh.visionSphereState().distMaxMeters.isFinite())
        assertNull(fresh.maxTouchDistanceMeters())
        assertNull(fresh.maxSitDistanceMeters())
    }

    @Test
    fun `furniture safe blocks non-owner version and getstatus probes while allowing owner probes and releases`() {
        val rlva = RlvaEngine(enabled = true)
        rlva.trustPolicy = RlvaTrustPolicy.forPreset(RlvaTrustPreset.FURNITURE_SAFE)
        val chairId = UUID.randomUUID()
        val collarId = UUID.randomUUID()
        val strangerOwner = UUID.randomUUID()
        val selfOwner = UUID.randomUUID()

        // Non-owner movement lock still applies under FURNITURE_SAFE.
        val _ = rlva.processCommand(chairId, "Chair", "@unsit=n", ownerId = strangerOwner, ownerAuthorized = false)
        assertFalse(rlva.canUnsit())

        // Non-owner probes are blocked with zero ReplyOnChannel effects and BLOCKED_BY_POLICY audit entries.
        val probeEffects = rlva.processCommand(
            objectId = chairId,
            objectName = "Chair",
            rawMessage = "@version=100,versionnew=100,versionnum=100,getstatus=100,getstatusall=100",
            ownerId = strangerOwner,
            ownerAuthorized = false,
        )
        assertTrue("Expected zero effects for non-owner probes under FURNITURE_SAFE", probeEffects.isEmpty())
        val recentFive = rlva.auditLog().take(5)
        assertEquals(5, recentFive.size)
        assertTrue(recentFive.all { it.outcome == RlvaAuditOutcome.BLOCKED_BY_POLICY })

        // Non-owner releases (=y, =rem, @clear) remain exempt so furniture cannot trap movement locks.
        val _ = rlva.processCommand(chairId, "Chair", "@unsit=y", ownerId = strangerOwner, ownerAuthorized = false)
        assertTrue(rlva.canUnsit())
        val _ = rlva.processCommand(chairId, "Chair", "@sit=n", ownerId = strangerOwner, ownerAuthorized = false)
        assertFalse(rlva.canSit())
        val _ = rlva.processCommand(chairId, "Chair", "@clear", ownerId = strangerOwner, ownerAuthorized = false)
        assertTrue(rlva.canSit())

        // Owner-authorized probes succeed under FURNITURE_SAFE.
        val ownerProbes = rlva.processCommand(
            objectId = collarId,
            objectName = "Collar",
            rawMessage = "@version=100,versionnew=101,versionnum=102,getstatus=103",
            ownerId = selfOwner,
            ownerAuthorized = true,
        )
        assertEquals(4, ownerProbes.size)
        assertTrue(ownerProbes.all { it is RlvaEffect.ReplyOnChannel })
    }

    @Test
    fun `unsupported and deferred commands record UNSUPPORTED without mutating restriction store`() {
        val rlva = RlvaEngine(enabled = true)
        val objId = UUID.randomUUID()

        val effects = rlva.processCommand(
            objId,
            "Relay",
            "@setgroup:12345=bogus,setdebug_secretkey:1=force,unknowncmd=n,getdebug_secretkey=99",
        )
        assertTrue(effects.isEmpty())
        assertTrue("Unsupported commands must add zero keys to restriction store", rlva.activeRestrictions().isEmpty())
        assertEquals(0, rlva.activeCount)
        val audit = rlva.auditLog()
        assertEquals(4, audit.size)
        assertTrue(audit.all { it.outcome == RlvaAuditOutcome.UNSUPPORTED })

        // Known supported command still applies and records APPLIED.
        val _ = rlva.processCommand(objId, "Relay", "@unsharedwear=n,unsharedunwear=n")
        assertFalse(rlva.canAttachUnshared())
        assertFalse(rlva.canDetachUnshared())
        assertEquals(2, rlva.activeCount)
        assertEquals(RlvaAuditOutcome.APPLIED, rlva.auditLog().first().outcome)
        assertEquals(RlvaCommandCategory.OUTFIT_AND_INVENTORY, rlva.auditLog().first().category)
    }

    @Test
    fun `unsharedwear and unsharedunwear gate manual non-RLV items while allowing RLV items and respecting opt-in`() {
        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val outfitsId = UUID(0, 3)
        val clothingId = UUID(0, 4)
        val objectsId = UUID(0, 5)
        val rlvShirtId = UUID(1, 1)
        val unsharedShirtId = UUID(1, 2)
        val rlvCuffId = UUID(1, 3)
        val unsharedRingId = UUID(1, 4)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                outfitsId to InventoryFolder(outfitsId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", typeDefault = 5, version = 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", typeDefault = 6, version = 1),
            ),
            items = mapOf(
                outfitsId to listOf(
                    InventoryItem(rlvShirtId, outfitsId, "RLV Shirt", assetType = 5, invType = 18, description = "", assetId = UUID(2, 1), flags = WearableType.SHIRT.code),
                    InventoryItem(rlvCuffId, outfitsId, "RLV Cuff", assetType = 6, invType = 6, description = "", assetId = UUID(2, 3)),
                ),
                clothingId to listOf(
                    InventoryItem(unsharedShirtId, clothingId, "Plain Shirt", assetType = 5, invType = 18, description = "", assetId = UUID(2, 2), flags = WearableType.SHIRT.code),
                ),
                objectsId to listOf(
                    InventoryItem(unsharedRingId, objectsId, "Plain Ring", assetType = 6, invType = 6, description = "", assetId = UUID(2, 4)),
                ),
            ),
            loaded = setOf(rootId, rlvRootId, outfitsId, clothingId, objectsId),
        )

        val rlva = RlvaEngine(enabled = false)
        val tracker = WornAttachmentTracker()
        val scene = SceneStore()
        val gate = AttachmentRlvaGate(
            rlva = rlva,
            wornAttachmentTracker = tracker,
            scene = scene,
            selfIdProvider = { null },
            inventoryProvider = { inv },
            attachedItemIdsProvider = { setOf(rlvCuffId, unsharedRingId) },
        )

        // Opt-in guarantee: when disabled, commands are strict no-ops and gate allows everything.
        val collarId = UUID.randomUUID()
        val _ = rlva.processCommand(collarId, "Collar", "@unsharedwear=n,unsharedunwear=n")
        assertTrue(rlva.canAttachUnshared())
        assertTrue(rlva.canDetachUnshared())
        assertTrue(
            gate.canAttachInventoryItem(
                unsharedRingId,
                unsharedRingId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
        assertTrue(gate.canWearWearable(WearableType.SHIRT, listOf(unsharedShirtId)).isAllowed)

        // Enable RLVa and apply @unsharedwear=n, @unsharedunwear=n.
        rlva.enabled = true
        val _ = rlva.processCommand(collarId, "Collar", "@unsharedwear=n,unsharedunwear=n")

        // Unshared items are blocked for manual wear/attach/detach/remove.
        assertFalse(
            gate.canAttachInventoryItem(
                unsharedRingId,
                unsharedRingId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
        assertFalse(gate.canDetachInventoryItem(unsharedRingId, unsharedRingId).isAllowed)
        assertFalse(gate.canWearWearable(WearableType.SHIRT, listOf(unsharedShirtId)).isAllowed)
        assertFalse(gate.canRemoveWearable(WearableType.SHIRT, listOf(unsharedShirtId)).isAllowed)

        // #RLV items remain allowed under @unsharedwear=n and @unsharedunwear=n.
        assertTrue(
            gate.canAttachInventoryItem(
                rlvCuffId,
                rlvCuffId,
                intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
            ).isAllowed,
        )
        assertTrue(gate.canDetachInventoryItem(rlvCuffId, rlvCuffId).isAllowed)
        assertTrue(gate.canWearWearable(WearableType.SHIRT, listOf(rlvShirtId)).isAllowed)
        assertTrue(gate.canRemoveWearable(WearableType.SHIRT, listOf(rlvShirtId)).isAllowed)
    }

    @Test
    fun `folder suffix parsing nostrip traversal and findfolders respect dot-folder exclusion`() {
        val leftHandPt = WornAttachmentTracker.pointIdForName("left hand")!!
        val neckPt = WornAttachmentTracker.pointIdForName("neck")!!
        assertEquals(leftHandPt, RlvaEngine.parseAttachPointFromFolderPath("Cuffs (left hand)"))
        assertEquals(leftHandPt, RlvaEngine.parseAttachPointFromFolderPath("Outfits/Cuffs (left hand)"))
        assertEquals(neckPt, RlvaEngine.parseAttachPointFromFolderPath("+Collar (neck)"))
        assertNull(RlvaEngine.parseAttachPointFromFolderPath("Outfits/Formal (2025)"))
        assertNull(RlvaEngine.parseAttachPointFromFolderPath("Outfits/Formal"))

        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val outfitsId = UUID(0, 3)
        val formalId = UUID(0, 4)
        val nostripId = UUID(0, 5)
        val nostripChildId = UUID(0, 6)
        val dotId = UUID(0, 7)
        val insideDotId = UUID(0, 8)
        val formalItem = InventoryItem(UUID(1, 1), formalId, "Formal Shirt", assetType = 5, invType = 18, description = "", assetId = UUID(2, 1), flags = 4)
        val nostripItem = InventoryItem(UUID(1, 2), nostripId, "Collar", assetType = 6, invType = 6, description = "", assetId = UUID(2, 2))
        val nostripNestedItem = InventoryItem(UUID(1, 3), nostripChildId, "Bell", assetType = 6, invType = 6, description = "", assetId = UUID(2, 3))

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
                outfitsId to InventoryFolder(outfitsId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
                formalId to InventoryFolder(formalId, outfitsId, "Formal Dress", typeDefault = -1, version = 1),
                nostripId to InventoryFolder(nostripId, outfitsId, "+Collar Dress", typeDefault = -1, version = 1),
                nostripChildId to InventoryFolder(nostripChildId, nostripId, "Bell", typeDefault = -1, version = 1),
                dotId to InventoryFolder(dotId, rlvRootId, ".Hidden", typeDefault = -1, version = 1),
                insideDotId to InventoryFolder(insideDotId, dotId, "Secret Dress", typeDefault = -1, version = 1),
            ),
            items = mapOf(
                formalId to listOf(formalItem),
                nostripId to listOf(nostripItem),
                nostripChildId to listOf(nostripNestedItem),
            ),
            loaded = setOf(rootId, rlvRootId, outfitsId, formalId, nostripId, nostripChildId, dotId, insideDotId),
        )

        val rlva = RlvaEngine(enabled = true)

        // @findfolders returns all visible matching folders and excludes dot-folders.
        val matches = rlva.findSharedFolderPaths(inv, "outfits&&dress")
        assertEquals(
            listOf("Outfits/+Collar Dress", "Outfits/+Collar Dress/Bell", "Outfits/Formal Dress"),
            matches.sorted(),
        )

        // Recursive detach (skipNostripDescendants = true) skips +Collar Dress and its descendants.
        val recursiveDetachItems = rlva.collectSharedFolderItems(inv, "Outfits", recursive = true, skipNostripDescendants = true)
            .map { it.second.id }
        assertEquals(listOf(formalItem.id), recursiveDetachItems)

        // Directly targeting the + nostrip folder detaches its items and non-+ children.
        val directTargetItems = rlva.collectSharedFolderItems(inv, "Outfits/+Collar Dress", recursive = true, skipNostripDescendants = true)
            .map { it.second.id }
        assertEquals(setOf(nostripItem.id, nostripNestedItem.id), directTargetItems.toSet())

        // Recursive attach (skipNostripDescendants = false) includes + nostrip folders.
        val recursiveAttachItems = rlva.collectSharedFolderItems(inv, "Outfits", recursive = true, skipNostripDescendants = false)
            .map { it.second.id }
        assertEquals(setOf(formalItem.id, nostripItem.id, nostripNestedItem.id), recursiveAttachItems.toSet())
    }

    @Test
    fun `rlva engine parses findfolders getpath getpathnew and all six this commands`() {
        val rlva = RlvaEngine(enabled = true)
        val objId = UUID.randomUUID()

        val effects = rlva.processCommand(
            objId,
            "Wardrobe",
            "@findfolders:outfits&&dress=701,getpath=702,getpathnew:left hand=703," +
                "attachthis=force,attachoverthis:neck=force,attachallthis=force," +
                "attachalloverthis:shirt=force,detachthis=force,detachallthis:left hand=force",
        )
        assertEquals(
            listOf(
                RlvaEffect.FindSharedFolders(701, "outfits&&dress"),
                RlvaEffect.QuerySharedPath(702, objId, option = "", returnAll = false),
                RlvaEffect.QuerySharedPath(703, objId, option = "left hand", returnAll = true),
                RlvaEffect.AttachThisSharedFolder(objId, option = "", recursive = false, replaceExisting = true),
                RlvaEffect.AttachThisSharedFolder(objId, option = "neck", recursive = false, replaceExisting = false),
                RlvaEffect.AttachThisSharedFolder(objId, option = "", recursive = true, replaceExisting = true),
                RlvaEffect.AttachThisSharedFolder(objId, option = "shirt", recursive = true, replaceExisting = false),
                RlvaEffect.DetachThisSharedFolder(objId, option = "", recursive = false),
                RlvaEffect.DetachThisSharedFolder(objId, option = "left hand", recursive = true),
            ),
            effects,
        )
    }

    @Test
    fun `session dispatches findfolders getpath getpathnew this commands attachpt suffix and nostrip detach`(): Unit = runBlocking {
        val cofId = UUID(0, 300)
        val rlvRootId = UUID(0, 301)
        val outfitsId = UUID(0, 302)
        val cuffsId = UUID(0, 303)
        val nostripCollarId = UUID(0, 304)
        val formalId = UUID(0, 305)
        val ringsId = UUID(0, 306)
        val dotHiddenId = UUID(0, 307)

        val shapeId = UUID(201, 1)
        val shapeAssetId = UUID(202, 1)
        val shirtId = UUID(201, 2)
        val shirtAssetId = UUID(202, 2)
        val cuffItemId = UUID(201, 3)
        val cuffAssetId = UUID(202, 3)
        val collarItemId = UUID(201, 4)
        val collarAssetId = UUID(202, 4)
        val ringItemId = UUID(201, 5)
        val ringAssetId = UUID(202, 5)

        val chatReplies = MutableStateFlow<List<Pair<Int, String>>>(emptyList())
        val rezAttachments = MutableStateFlow<List<Pair<UUID, Int>>>(emptyList())
        val detachRequests = MutableStateFlow<List<UUID>>(emptyList())

        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            onUdpPacket = { pkt ->
                when (pkt.messageId) {
                    Msg.ChatFromViewer -> {
                        val decoded = decodeChatFromViewer(pkt.body)
                        chatReplies.update { it + decoded }
                    }

                    Msg.RezSingleAttachmentFromInv -> {
                        val decoded = decodeRezSingleAttachment(pkt.body)
                        rezAttachments.update { it + decoded }
                    }

                    Msg.DetachAttachmentIntoInv -> {
                        val decoded = decodeDetachAttachmentIntoInv(pkt.body)
                        detachRequests.update { it + decoded }
                    }
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(cuffsId, outfitsId, "Cuffs (left hand)", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(nostripCollarId, outfitsId, "+Collar (neck)", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(formalId, outfitsId, "Formal Cuffs", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(ringsId, rlvRootId, "Rings (left hand)", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(dotHiddenId, rlvRootId, ".Hidden Cuffs", typeDefault = -1),
            )
            extraFolderItems[cuffsId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = cuffItemId,
                    parentId = cuffsId,
                    name = "Silver Cuff",
                    assetType = 6,
                    invType = 6,
                    assetId = cuffAssetId,
                ),
            )
            extraFolderItems[nostripCollarId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = collarItemId,
                    parentId = nostripCollarId,
                    name = "Gold Collar",
                    assetType = 6,
                    invType = 6,
                    assetId = collarAssetId,
                ),
            )
            extraFolderItems[formalId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shirtId,
                    parentId = formalId,
                    name = "Formal Shirt",
                    assetType = 5,
                    invType = 18,
                    assetId = shirtAssetId,
                    flags = WearableType.SHIRT.code,
                ),
            )
            extraFolderItems[ringsId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = ringItemId,
                    parentId = ringsId,
                    name = "Ruby Ring",
                    assetType = 6,
                    invType = 6,
                    assetId = ringAssetId,
                ),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-parity-test"),
                )
                session.connect(login)
                val _ = session.agentPosition.awaitStateValue(timeoutMs = 5_000L, what = "agent position") { it }
                grid.sendAgentWearablesUpdate(
                    listOf(
                        WornWearable(WearableType.SHAPE, shapeId, shapeAssetId, "Base Shape"),
                        WornWearable(WearableType.SHIRT, shirtId, shirtAssetId, "Formal Shirt"),
                    ),
                )
                val _ = session.wornWearables.awaitState(timeoutMs = 5_000L, what = "wearables synced") {
                    WearableType.SHIRT in it
                }
                session.setRlvaEnabled(true)

                val leftHandPt = WornAttachmentTracker.pointIdForName("left hand")!!
                val neckPt = WornAttachmentTracker.pointIdForName("neck")!!
                val controllerId = UUID.randomUUID()

                // 1. @attach:Outfits/Cuffs (left hand)=force parses (left hand) -> point ID 5.
                val attachCuffsEffects = session.rlva.processCommand(
                    controllerId,
                    "Wardrobe",
                    "@attach:Outfits/Cuffs (left hand)=force",
                )
                session.dispatchRlvaEffects(attachCuffsEffects)
                val cuffRez = rezAttachments.awaitStateValue(timeoutMs = 5_000L, what = "cuff RezSingleAttachmentFromInv") { list ->
                    list.firstOrNull { it.first == cuffItemId }
                }
                assertEquals(leftHandPt, cuffRez.second and 0x7F)

                // 2. Per-point @attach:left hand=n blocks attaching from Rings (left hand).
                rezAttachments.value = emptyList()
                val _ = session.rlva.processCommand(controllerId, "Lock", "@attach:left hand=n")
                val blockedRingEffects = session.rlva.processCommand(
                    controllerId,
                    "Wardrobe",
                    "@attachover:Rings (left hand)=force,getinv=899",
                )
                session.dispatchRlvaEffects(blockedRingEffects)
                val _ = chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "barrier getinv=899 reply") { list ->
                    list.firstOrNull { it.first == 899 }?.second
                }
                assertTrue(
                    "Expected @attach:left hand=n to block attaching Rings (left hand)",
                    rezAttachments.value.none { it.first == ringItemId },
                )
                val _ = session.rlva.processCommand(controllerId, "Lock", "@attach:left hand=y")

                // Attach ring additively onto left hand so two #RLV items occupy left hand.
                val ringEffects = session.rlva.processCommand(
                    controllerId,
                    "Wardrobe",
                    "@attachover:Rings (left hand)=force",
                )
                session.dispatchRlvaEffects(ringEffects)
                val ringRez = rezAttachments.awaitStateValue(timeoutMs = 5_000L, what = "ring RezSingleAttachmentFromInv") { list ->
                    list.firstOrNull { it.first == ringItemId }
                }
                assertEquals(leftHandPt or Messages.ATTACHMENT_ADD_FLAG, ringRez.second)

                // 3. @findfolders returns all visible matching folders (excluding .Hidden Cuffs).
                val findEffects = session.rlva.processCommand(controllerId, "Wardrobe", "@findfolders:cuffs=810")
                session.dispatchRlvaEffects(findEffects)
                val findReply = chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "findfolders reply") { list ->
                    list.firstOrNull { it.first == 810 }?.second
                }
                assertEquals(
                    listOf("Outfits/Cuffs (left hand)", "Outfits/Formal Cuffs"),
                    findReply.split(',').sorted(),
                )

                // 4. @getpath and @getpathnew for issuing object, attachment point, and clothing layer.
                val selfLocalId = session.scene.findByFullId(session.agentId)?.localId ?: 90_000L.also {
                    session.scene.putForTest(SimObject(localId = it, fullId = session.agentId, pcode = 47))
                }
                val collarSceneFullId = UUID.randomUUID()
                session.scene.putForTest(
                    SimObject(
                        localId = 90_001L,
                        fullId = collarSceneFullId,
                        parentId = selfLocalId,
                        attachmentPoint = neckPt,
                        attachItemId = collarItemId,
                    ),
                )
                val pathEffects = session.rlva.processCommand(
                    collarSceneFullId,
                    "Gold Collar",
                    "@getpath=811,getpath:shirt=812,getpath:left hand=813,getpathnew:left hand=814",
                )
                session.dispatchRlvaEffects(pathEffects)
                assertEquals(
                    "Outfits/+Collar (neck)",
                    chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "getpath=811") { list ->
                        list.firstOrNull { it.first == 811 }?.second
                    },
                )
                assertEquals(
                    "Outfits/Formal Cuffs",
                    chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "getpath:shirt=812") { list ->
                        list.firstOrNull { it.first == 812 }?.second
                    },
                )
                val singleLeftHandPath = chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "getpath:left hand=813") { list ->
                    list.firstOrNull { it.first == 813 }?.second
                }
                assertTrue(
                    "Expected single path for @getpath:left hand, got $singleLeftHandPath",
                    singleLeftHandPath == "Outfits/Cuffs (left hand)" || singleLeftHandPath == "Rings (left hand)",
                )
                val allLeftHandPaths = chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "getpathnew:left hand=814") { list ->
                    list.firstOrNull { it.first == 814 }?.second
                }
                assertEquals(
                    listOf("Outfits/Cuffs (left hand)", "Rings (left hand)"),
                    allLeftHandPaths.split(',').sorted(),
                )

                // 5. @attachthis=force from collar attaches Outfits/+Collar (neck) onto neck.
                rezAttachments.value = emptyList()
                val attachThisEffects = session.rlva.processCommand(collarSceneFullId, "Gold Collar", "@attachthis=force")
                session.dispatchRlvaEffects(attachThisEffects)
                val collarRez = rezAttachments.awaitStateValue(timeoutMs = 5_000L, what = "@attachthis collar rez") { list ->
                    list.firstOrNull { it.first == collarItemId }
                }
                assertEquals(neckPt, collarRez.second and 0x7F)

                // 6. Recursive @detachall:Outfits=force detaches cuff but preserves +Collar (neck).
                detachRequests.value = emptyList()
                val detachAllEffects = session.rlva.processCommand(controllerId, "Wardrobe", "@detachall:Outfits=force")
                session.dispatchRlvaEffects(detachAllEffects)
                val detachedCuff = detachRequests.awaitStateValue(timeoutMs = 5_000L, what = "@detachall cuff detach") { list ->
                    list.firstOrNull { it == cuffItemId }
                }
                assertNotNull("Expected cuff to be detached by @detachall:Outfits=force", detachedCuff)
                assertFalse(
                    "Expected +Collar (neck) to be preserved by recursive @detachall:Outfits=force",
                    collarItemId in detachRequests.value,
                )

                // 7. @detachthis=force from collar directly targets +Collar (neck) and detaches it.
                val detachThisEffects = session.rlva.processCommand(collarSceneFullId, "Gold Collar", "@detachthis=force")
                session.dispatchRlvaEffects(detachThisEffects)
                val detachedCollar = detachRequests.awaitStateValue(timeoutMs = 5_000L, what = "@detachthis collar detach") { list ->
                    list.firstOrNull { it == collarItemId }
                }
                assertNotNull("Expected @detachthis to detach directly targeted +Collar (neck)", detachedCollar)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `scripted shared attach blocks moving locked worn attachment via AT_LINK while allowing same-point attach`(): Unit = runBlocking {
        val cofId = UUID(0, 400)
        val rlvRootId = UUID(0, 401)
        val lockedCollarFolderId = UUID(0, 402)
        val unlockedMoveFolderId = UUID(0, 403)
        val unlockedSameFolderId = UUID(0, 404)

        val collarItemId = UUID(301, 1)
        val collarAssetId = UUID(302, 1)
        val collarLinkMoveId = UUID(301, 2)
        val collarLinkSameId = UUID(301, 3)

        val chatReplies = MutableStateFlow<List<Pair<Int, String>>>(emptyList())
        val rezAttachments = MutableStateFlow<List<Pair<UUID, Int>>>(emptyList())

        val grid = MockGrid().apply {
            onUdpPacket = { pkt ->
                when (pkt.messageId) {
                    Msg.ChatFromViewer -> chatReplies.update { it + decodeChatFromViewer(pkt.body) }
                    Msg.RezSingleAttachmentFromInv -> rezAttachments.update { it + decodeRezSingleAttachment(pkt.body) }
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedCollarFolderId, rlvRootId, "LockedCollar", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedMoveFolderId, rlvRootId, "UnlockedMove (chest)", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedSameFolderId, rlvRootId, "UnlockedSame (neck)", typeDefault = -1),
            )
            extraFolderItems[lockedCollarFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = collarItemId,
                    parentId = lockedCollarFolderId,
                    name = "Gold Collar",
                    assetType = 6,
                    invType = 6,
                    assetId = collarAssetId,
                ),
            )
            extraFolderItems[unlockedMoveFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = collarLinkMoveId,
                    parentId = unlockedMoveFolderId,
                    name = "Gold Collar",
                    assetType = 24,
                    invType = 6,
                    assetId = collarItemId,
                ),
            )
            extraFolderItems[unlockedSameFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = collarLinkSameId,
                    parentId = unlockedSameFolderId,
                    name = "Gold Collar",
                    assetType = 24,
                    invType = 6,
                    assetId = collarItemId,
                ),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-point-move-test"),
                )
                session.connect(login)
                val _ = session.agentPosition.awaitStateValue(timeoutMs = 5_000L, what = "agent position") { it }
                session.setRlvaEnabled(true)

                val neckPt = WornAttachmentTracker.pointIdForName("neck")!!
                val selfLocalId = session.scene.findByFullId(session.agentId)?.localId ?: 91_000L.also {
                    session.scene.putForTest(SimObject(localId = it, fullId = session.agentId, pcode = 47))
                }
                val collarSceneFullId = UUID.randomUUID()
                session.scene.putForTest(
                    SimObject(
                        localId = 91_001L,
                        fullId = collarSceneFullId,
                        parentId = selfLocalId,
                        attachmentPoint = neckPt,
                        attachItemId = collarItemId,
                    ),
                )

                val controllerId = UUID.randomUUID()
                // Lock collar with @detach=n and attempt to relocate it to chest via AT_LINK folder.
                val _ = session.rlva.processCommand(collarSceneFullId, "Gold Collar", "@detach=n")
                val moveSelfLockedEffects = session.rlva.processCommand(
                    controllerId,
                    "Wardrobe",
                    "@attach:UnlockedMove (chest)=force,getinv=910",
                )
                session.dispatchRlvaEffects(moveSelfLockedEffects)
                val _ = chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "barrier getinv=910") { list ->
                    list.firstOrNull { it.first == 910 }?.second
                }
                assertTrue(
                    "Expected @detach=n to block relocating worn collar via UnlockedMove (chest)",
                    rezAttachments.value.none { it.first == collarItemId },
                )

                // Same-point re-attach via UnlockedSame (neck) must still succeed under @detach=n.
                val samePointEffects = session.rlva.processCommand(
                    controllerId,
                    "Wardrobe",
                    "@attach:UnlockedSame (neck)=force",
                )
                session.dispatchRlvaEffects(samePointEffects)
                val samePointRez = rezAttachments.awaitStateValue(timeoutMs = 5_000L, what = "same-point collar rez") { list ->
                    list.firstOrNull { it.first == collarItemId }
                }
                assertEquals(neckPt, samePointRez.second and 0x7F)

                // Release @detach=n, apply point lock @detach:neck=n, and verify relocation to chest is still blocked.
                rezAttachments.value = emptyList()
                val _ = session.rlva.processCommand(collarSceneFullId, "Gold Collar", "@clear")
                val _ = session.rlva.processCommand(controllerId, "PointLock", "@detach:neck=n")
                val movePointLockedEffects = session.rlva.processCommand(
                    controllerId,
                    "Wardrobe",
                    "@attach:UnlockedMove (chest)=force,getinv=911",
                )
                session.dispatchRlvaEffects(movePointLockedEffects)
                val _ = chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "barrier getinv=911") { list ->
                    list.firstOrNull { it.first == 911 }?.second
                }
                assertTrue(
                    "Expected @detach:neck=n to block relocating worn collar via UnlockedMove (chest)",
                    rezAttachments.value.none { it.first == collarItemId },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `scripted shared detach preserves worn wearable and COF link when locked in another RLV folder`(): Unit = runBlocking {
        val cofId = UUID(0, 500)
        val rlvRootId = UUID(0, 501)
        val lockedOutfitId = UUID(0, 502)
        val unlockedFolderId = UUID(0, 503)

        val shapeId = UUID(401, 1)
        val shapeAssetId = UUID(402, 1)
        val lockedShirtId = UUID(401, 2)
        val lockedShirtAssetId = UUID(402, 2)
        val unlockedShirtLinkId = UUID(401, 3)
        val cofShirtLinkId = UUID(401, 4)
        val cofOnlyPantsId = UUID(401, 5)
        val cofOnlyPantsAssetId = UUID(402, 5)
        val unlockedPantsLinkId = UUID(401, 6)
        val cofPantsLinkId = UUID(401, 7)

        val chatReplies = MutableStateFlow<List<Pair<Int, String>>>(emptyList())
        val removedInventoryPackets = MutableStateFlow<List<Int>>(emptyList())

        val grid = MockGrid().apply {
            onUdpPacket = { pkt ->
                when (pkt.messageId) {
                    Msg.ChatFromViewer -> chatReplies.update { it + decodeChatFromViewer(pkt.body) }

                    Msg.RemoveInventoryItem -> {
                        removedInventoryPackets.update { it + pkt.messageId }
                    }
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedOutfitId, rlvRootId, "LockedOutfit", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedFolderId, rlvRootId, "UnlockedFolder", typeDefault = -1),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = cofShirtLinkId,
                    parentId = cofId,
                    name = "Locked Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = lockedShirtId,
                    flags = WearableType.SHIRT.code,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = cofPantsLinkId,
                    parentId = cofId,
                    name = "Locked Pants",
                    assetType = 24,
                    invType = 18,
                    assetId = cofOnlyPantsId,
                    flags = WearableType.PANTS.code,
                ),
            )
            extraFolderItems[lockedOutfitId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = lockedShirtId,
                    parentId = lockedOutfitId,
                    name = "Locked Shirt",
                    assetType = 5,
                    invType = 18,
                    assetId = lockedShirtAssetId,
                    flags = WearableType.SHIRT.code,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = cofOnlyPantsId,
                    parentId = lockedOutfitId,
                    name = "Locked Pants",
                    assetType = 5,
                    invType = 18,
                    assetId = cofOnlyPantsAssetId,
                    flags = WearableType.PANTS.code,
                ),
            )
            extraFolderItems[unlockedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = unlockedShirtLinkId,
                    parentId = unlockedFolderId,
                    name = "Locked Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = lockedShirtId,
                    flags = WearableType.SHIRT.code,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = unlockedPantsLinkId,
                    parentId = unlockedFolderId,
                    name = "Locked Pants",
                    assetType = 24,
                    invType = 18,
                    assetId = cofOnlyPantsId,
                    flags = WearableType.PANTS.code,
                ),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-wearable-lock-test"),
                )
                session.connect(login)
                val _ = session.agentPosition.awaitStateValue(timeoutMs = 5_000L, what = "agent position") { it }
                grid.sendAgentWearablesUpdate(
                    listOf(
                        WornWearable(WearableType.SHAPE, shapeId, shapeAssetId, "Base Shape"),
                        WornWearable(WearableType.SHIRT, lockedShirtId, lockedShirtAssetId, "Locked Shirt"),
                    ),
                    serial = 10L,
                )
                val _ = session.wornWearables.awaitState(timeoutMs = 5_000L, what = "wearables synced") {
                    WearableType.SHIRT in it
                }
                // Load COF and LockedOutfit so inventory index knows both the COF links and the locked folder.
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(lockedOutfitId)
                val _ = session.inventory.awaitState(timeoutMs = 5_000L, what = "COF and LockedOutfit loaded") { inv ->
                    cofId in inv.loaded && lockedOutfitId in inv.loaded
                }
                session.setRlvaEnabled(true)

                val controllerId = UUID.randomUUID()
                val _ = session.rlva.processCommand(controllerId, "OutfitLock", "@detach:LockedOutfit=n")
                val detachEffects = session.rlva.processCommand(
                    controllerId,
                    "Wardrobe",
                    "@detach:UnlockedFolder=force,getinv=920",
                )
                session.dispatchRlvaEffects(detachEffects)
                val _ = chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "barrier getinv=920") { list ->
                    list.firstOrNull { it.first == 920 }?.second
                }

                // Both the active worn shirt and the COF links (for active shirt and COF-only pants) must remain intact.
                assertEquals(
                    listOf(lockedShirtId),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )
                assertTrue(
                    "Expected no COF link removal packets while wearables are locked in LockedOutfit",
                    removedInventoryPackets.value.isEmpty(),
                )
                assertTrue(
                    "Expected COF shirt link to remain in Current Outfit",
                    session.inventory.value.items[cofId].orEmpty().any { it.id == cofShirtLinkId },
                )
                assertTrue(
                    "Expected COF pants link to remain in Current Outfit",
                    session.inventory.value.items[cofId].orEmpty().any { it.id == cofPantsLinkId },
                )

                // Once LockedOutfit is unlocked, @detach:UnlockedFolder=force strips the shirt and cleans up COF links.
                val _ = session.rlva.processCommand(controllerId, "OutfitLock", "@detach:LockedOutfit=y")
                val unlockDetachEffects = session.rlva.processCommand(
                    controllerId,
                    "Wardrobe",
                    "@detach:UnlockedFolder=force,getinv=921",
                )
                session.dispatchRlvaEffects(unlockDetachEffects)
                val _ = chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "barrier getinv=921") { list ->
                    list.firstOrNull { it.first == 921 }?.second
                }
                assertTrue(
                    "Expected unlocked shirt to be removed from wornWearables",
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().isEmpty(),
                )
                assertTrue(
                    "Expected COF link removal after unlocking LockedOutfit",
                    removedInventoryPackets.value.isNotEmpty(),
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `async detachthis folder lock and unlock dispatch notify only when restriction state changes`(): Unit = runBlocking {
        val chatReplies = MutableStateFlow<List<Pair<Int, String>>>(emptyList())
        val rlvRootId = UUID(0, 601)
        val outfitsId = UUID(0, 602)
        val collarFolderId = UUID(0, 603)
        val cofId = UUID(0, 600)
        val collarItemId = UUID(501, 1)
        val collarSceneId = UUID(501, 2)
        val relayId = UUID(501, 3)

        val grid = MockGrid().apply {
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.ChatFromViewer) {
                    chatReplies.update { it + decodeChatFromViewer(pkt.body) }
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(collarFolderId, outfitsId, "Collar", typeDefault = -1),
            )
            extraFolderItems[collarFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = collarItemId,
                    parentId = collarFolderId,
                    name = "Collar",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(502, 1),
                ),
            )
            extraFolderItems[cofId] = emptyList()
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-this-lock-notify"),
                )
                session.connect(login)
                val _ = session.agentPosition.awaitStateValue(timeoutMs = 5_000L, what = "agent position") { it }
                val selfLocalId = 100L
                session.scene.putForTest(
                    SimObject(
                        localId = selfLocalId,
                        fullId = session.selfId!!,
                        parentId = 0L,
                        pcode = app.linkpoint.core.scene.PCode.AVATAR,
                        attachmentPoint = 0,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 101L,
                        fullId = collarSceneId,
                        parentId = selfLocalId,
                        pcode = app.linkpoint.core.scene.PCode.PRIM,
                        attachmentPoint = 1,
                        attachItemId = collarItemId,
                    ),
                )
                session.setRlvaEnabled(true)

                val _ = session.rlva.processCommand(relayId, "Relay", "@notify:6200=add")

                // First @detachthis=n locks outfits/collar and dispatches /detach:outfits/collar=n.
                val lockEffects = session.rlva.processCommand(collarSceneId, "Collar", "@detachthis=n")
                session.dispatchRlvaEffects(lockEffects)
                val _ = chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "notify /detach:outfits/collar=n") { list ->
                    list.firstOrNull { it == (6200 to "/detach:outfits/collar=n") }
                }

                // Duplicate @detachthis=n must not emit a second /detach:outfits/collar=n.
                val dupLockEffects = session.rlva.processCommand(collarSceneId, "Collar", "@detachthis=n,getinv=6201")
                session.dispatchRlvaEffects(dupLockEffects)
                val _ = chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "barrier getinv=6201") { list ->
                    list.firstOrNull { it.first == 6201 }
                }
                assertEquals(
                    "Duplicate @detachthis=n must not emit duplicate @notify",
                    1,
                    chatReplies.value.count { it == (6200 to "/detach:outfits/collar=n") },
                )

                // @detachthis=y unlocks outfits/collar and dispatches /detach:outfits/collar=y.
                val unlockEffects = session.rlva.processCommand(collarSceneId, "Collar", "@detachthis=y")
                session.dispatchRlvaEffects(unlockEffects)
                val _ = chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "notify /detach:outfits/collar=y") { list ->
                    list.firstOrNull { it == (6200 to "/detach:outfits/collar=y") }
                }

                // Duplicate @detachthis=y must not emit a second /detach:outfits/collar=y.
                val dupUnlockEffects = session.rlva.processCommand(collarSceneId, "Collar", "@detachthis=y,getinv=6202")
                session.dispatchRlvaEffects(dupUnlockEffects)
                val _ = chatReplies.awaitStateValue(timeoutMs = 5_000L, what = "barrier getinv=6202") { list ->
                    list.firstOrNull { it.first == 6202 }
                }
                assertEquals(
                    "Duplicate @detachthis=y must not emit duplicate @notify",
                    1,
                    chatReplies.value.count { it == (6200 to "/detach:outfits/collar=y") },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
