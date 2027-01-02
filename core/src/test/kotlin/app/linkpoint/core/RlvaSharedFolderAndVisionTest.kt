package app.linkpoint.core

import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupParcelInfo
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableLayerOrderPlanner
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaAuditOutcome
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaMutationOrigin
import app.linkpoint.core.tools.RlvaVisionSphereState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RlvaSharedFolderAndVisionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun buildSampleSharedInventory(): Triple<InventoryState, Map<String, UUID>, Map<String, UUID>> {
        val rootId = UUID(0, 1)
        val rlvRootId = UUID(0, 2)
        val outfitsId = UUID(0, 3)
        val formalId = UUID(0, 4)
        val casualId = UUID(0, 5)
        val dotHiddenId = UUID(0, 6)
        val insideDotId = UUID(0, 7)
        val emptyDirId = UUID(0, 8)

        val shirtItemId = UUID(1, 1)
        val jacketItemId = UUID(1, 2)
        val cuffAttachmentId = UUID(1, 3)
        val shoesItemId = UUID(1, 4)
        val hiddenCollarId = UUID(1, 5)
        val notecardId = UUID(1, 6)

        val folders = mapOf(
            rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", typeDefault = -1, version = 1),
            outfitsId to InventoryFolder(outfitsId, rlvRootId, "Outfits", typeDefault = -1, version = 1),
            formalId to InventoryFolder(formalId, outfitsId, "Formal", typeDefault = -1, version = 1),
            casualId to InventoryFolder(casualId, outfitsId, "Casual", typeDefault = -1, version = 1),
            dotHiddenId to InventoryFolder(dotHiddenId, rlvRootId, ".Private", typeDefault = -1, version = 1),
            insideDotId to InventoryFolder(insideDotId, dotHiddenId, "SecretFormal", typeDefault = -1, version = 1),
            emptyDirId to InventoryFolder(emptyDirId, rlvRootId, "Empty", typeDefault = -1, version = 1),
        )
        val items = mapOf(
            formalId to listOf(
                InventoryItem(shirtItemId, formalId, "Silk Shirt", assetType = 5, invType = 18, description = "", assetId = UUID(2, 1), flags = 4),
                InventoryItem(jacketItemId, formalId, "Velvet Jacket", assetType = 5, invType = 18, description = "", assetId = UUID(2, 2), flags = 8),
                InventoryItem(notecardId, formalId, "Readme", assetType = 7, invType = 7, description = "", assetId = UUID(2, 3)),
            ),
            casualId to listOf(
                InventoryItem(cuffAttachmentId, casualId, "Wrist Cuff", assetType = 6, invType = 6, description = "", assetId = UUID(2, 4)),
                InventoryItem(shoesItemId, casualId, "Boots", assetType = 5, invType = 18, description = "", assetId = UUID(2, 5), flags = 6),
            ),
            dotHiddenId to listOf(
                InventoryItem(hiddenCollarId, dotHiddenId, "Hidden Collar", assetType = 6, invType = 6, description = "", assetId = UUID(2, 6)),
            ),
        )
        val state = InventoryState(rootId = rootId, folders = folders, items = items, loaded = folders.keys)
        val folderMap = mapOf(
            "root" to rootId,
            "rlv" to rlvRootId,
            "outfits" to outfitsId,
            "formal" to formalId,
            "casual" to casualId,
            "dot" to dotHiddenId,
            "empty" to emptyDirId,
        )
        val itemMap = mapOf(
            "shirt" to shirtItemId,
            "jacket" to jacketItemId,
            "cuff" to cuffAttachmentId,
            "shoes" to shoesItemId,
            "hidden" to hiddenCollarId,
        )
        return Triple(state, folderMap, itemMap)
    }

    @Test
    fun `shared folder lookup excludes dot folders and computes accurate getinvworn bitmasks`() {
        val (inv, _, items) = buildSampleSharedInventory()
        val rlva = RlvaEngine(enabled = true)

        // Path resolution works case-insensitively and ignores dot-folders.
        assertNotNull(rlva.resolveSharedFolder(inv, ""))
        assertEquals("Formal", rlva.resolveSharedFolder(inv, "outfits/formal")?.name)
        assertNull(rlva.resolveSharedFolder(inv, ".Private"))
        assertNull(rlva.resolveSharedFolder(inv, ".Private/SecretFormal"))

        // @getinv excludes .Private and lists visible subfolders alphabetically.
        assertEquals("Empty,Outfits", rlva.querySharedFolderReply(inv, "", includeWornState = false, wornItemIds = emptySet()))
        assertEquals("Casual,Formal", rlva.querySharedFolderReply(inv, "Outfits", includeWornState = false, wornItemIds = emptySet()))

        // @getinvworn bitmasks:
        // None worn: Formal has 2 direct wearables (notecard ignored) -> 10, Casual -> 10, Outfits has 0 direct + unworn descendants -> 01.
        assertEquals(
            "|01,Empty|00,Outfits|01",
            rlva.querySharedFolderReply(inv, "", includeWornState = true, wornItemIds = emptySet()),
        )

        // Partial worn: 1 of 2 items in Formal worn -> Formal=20, Casual=10, Outfits=02.
        assertEquals(
            "|02,Casual|10,Formal|20",
            rlva.querySharedFolderReply(inv, "Outfits", includeWornState = true, wornItemIds = setOf(items.getValue("shirt"))),
        )

        // All Formal worn, none Casual worn -> Formal=30, Casual=10, Outfits=02.
        assertEquals(
            "|02,Casual|10,Formal|30",
            rlva.querySharedFolderReply(
                inv,
                "Outfits",
                includeWornState = true,
                wornItemIds = setOf(items.getValue("shirt"), items.getValue("jacket")),
            ),
        )

        // All items across Formal and Casual worn -> Formal=30, Casual=30, Outfits=03, #RLV=03.
        val allWorn = setOf(items.getValue("shirt"), items.getValue("jacket"), items.getValue("cuff"), items.getValue("shoes"))
        assertEquals(
            "|03,Empty|00,Outfits|03",
            rlva.querySharedFolderReply(inv, "", includeWornState = true, wornItemIds = allWorn),
        )

        // @findfolder supports && criteria and ignores .Private/SecretFormal.
        assertEquals("Outfits/Formal", rlva.findSharedFolderPath(inv, "outfits&&form"))
        assertEquals("", rlva.findSharedFolderPath(inv, "secret"))
    }

    @Test
    fun `folder attach and detach commands parse effects and enforce folder lock states`() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()

        val effects = rlva.processCommand(
            collarId,
            "Collar",
            "@findfolder:outfits&&formal=77,attach:Outfits/Formal=force,attachover:Outfits/Casual=force,detach:Outfits/Formal=force",
        )
        assertEquals(RlvaEffect.FindSharedFolder(77, "outfits&&formal"), effects[0])
        assertEquals(RlvaEffect.AttachSharedFolder("Outfits/Formal", recursive = false, replaceExisting = true), effects[1])
        assertEquals(RlvaEffect.AttachSharedFolder("Outfits/Casual", recursive = false, replaceExisting = false), effects[2])
        assertEquals(RlvaEffect.DetachSharedFolder("Outfits/Formal", recursive = false), effects[3])

        // Exact-folder @detach and @attach lock only the targeted folder; recursive @detachall / @attachall propagate to subfolders.
        assertTrue(rlva.canDetachSharedFolder("Outfits/Formal"))
        assertTrue(rlva.canAttachSharedFolder("Outfits/Formal"))

        rlva.processCommand(collarId, "Collar", "@detach:Outfits=n,attach:Outfits/Casual=n")
        assertFalse(rlva.canDetachSharedFolder("Outfits"))
        assertTrue(rlva.canDetachSharedFolder("Outfits/Formal"))
        assertFalse(rlva.canAttachSharedFolder("Outfits/Casual"))
        assertTrue(rlva.canAttachSharedFolder("Outfits/Formal"))

        // Recursive @detachall locks both parent and nested subfolders.
        rlva.processCommand(collarId, "Collar", "@detachall:Outfits=n")
        assertFalse(rlva.canDetachSharedFolder("Outfits"))
        assertFalse(rlva.canDetachSharedFolder("Outfits/Formal"))
        assertTrue(rlva.isFolderLocked("Outfits/Formal"))

        // Clearing exact @detach:Outfits=y must NOT clear recursive @detachall:Outfits=n.
        rlva.processCommand(collarId, "Collar", "@detach:Outfits=y,attach:Outfits/Casual=y")
        assertFalse(rlva.canDetachSharedFolder("Outfits/Formal"))
        assertTrue(rlva.canAttachSharedFolder("Outfits/Casual"))

        // Clearing @detachall:Outfits=y unlocks immediately.
        rlva.processCommand(collarId, "Collar", "@detachall:Outfits=y")
        assertTrue(rlva.canDetachSharedFolder("Outfits/Formal"))
        assertFalse(rlva.isFolderLocked("Outfits/Formal"))
    }

    @Test
    fun `reverse shared folder ancestry resolves paths ignores dot folders and guards against cycles`() {
        val (inv, folders, items) = buildSampleSharedInventory()
        val rlva = RlvaEngine(enabled = true)

        assertEquals("", rlva.resolveSharedFolderPathForFolder(inv, folders.getValue("rlv")))
        assertEquals("Outfits", rlva.resolveSharedFolderPathForFolder(inv, folders.getValue("outfits")))
        assertEquals("Outfits/Formal", rlva.resolveSharedFolderPathForFolder(inv, folders.getValue("formal")))
        assertEquals("Outfits/Formal", rlva.resolveSharedFolderPathForItem(inv, items.getValue("shirt")))
        assertEquals("Outfits/Casual", rlva.resolveSharedFolderPathForItem(inv, items.getValue("cuff")))

        // Dot-folders and items inside dot-folders are invisible to #RLV.
        assertNull(rlva.resolveSharedFolderPathForFolder(inv, folders.getValue("dot")))
        assertNull(rlva.resolveSharedFolderPathForItem(inv, items.getValue("hidden")))
        assertNull(rlva.resolveSharedFolderPathForFolder(inv, folders.getValue("root")))

        // Link outside #RLV pointing to target inside #RLV resolves to the target's #RLV path.
        val cofId = UUID(0, 99)
        val cofLinkId = UUID(9, 1)
        val outsideItemId = UUID(9, 2)
        val invWithCof = inv.copy(
            folders = inv.folders + (cofId to InventoryFolder(cofId, folders.getValue("root"), "Current Outfit", typeDefault = 46, version = 1)),
            items = inv.items + (
                cofId to listOf(
                    InventoryItem(cofLinkId, cofId, "Silk Shirt Link", assetType = 24, invType = 18, description = "", assetId = items.getValue("shirt")),
                    InventoryItem(outsideItemId, cofId, "Plain Hat", assetType = 6, invType = 6, description = "", assetId = UUID(9, 3)),
                )
                ),
        )
        assertEquals("Outfits/Formal", rlva.resolveSharedFolderPathForItem(invWithCof, cofLinkId))
        assertNull(rlva.resolveSharedFolderPathForItem(invWithCof, outsideItemId))

        // Cyclic folder parent pointers terminate cleanly with null.
        val cycA = UUID(8, 1)
        val cycB = UUID(8, 2)
        val cycInv = inv.copy(
            folders = inv.folders + mapOf(
                cycA to InventoryFolder(cycA, cycB, "CycleA", typeDefault = -1, version = 1),
                cycB to InventoryFolder(cycB, cycA, "CycleB", typeDefault = -1, version = 1),
            ),
        )
        assertNull(rlva.resolveSharedFolderPathForFolder(cycInv, cycA))
    }

    @Test
    fun `non-force attachover attachall attachallover and detachall keys stay isolated and bare attach locks shared folders`() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val otherId = UUID.randomUUID()

        // Bare @attach=n blocks attaching from any #RLV folder (including root).
        rlva.processCommand(collarId, "Collar", "@attach=n")
        assertFalse(rlva.canAttachSharedFolder(""))
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal"))
        rlva.processCommand(collarId, "Collar", "@attach=y")
        assertTrue(rlva.canAttachSharedFolder("Outfits/Formal"))

        // Clearing @attach:<folder>=y must not clear @attachover:<folder>=n or @attachall:<folder>=n.
        rlva.processCommand(collarId, "Collar", "@attach:Outfits=n,attachover:Outfits=n,attachall:Outfits=n")
        assertFalse(rlva.canAttachSharedFolder("Outfits"))
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal"))

        rlva.processCommand(collarId, "Collar", "@attach:Outfits=y")
        assertFalse(rlva.canAttachSharedFolder("Outfits"))
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal"))

        rlva.processCommand(collarId, "Collar", "@attachall:Outfits=y")
        assertFalse("Exact @attachover:Outfits=n must still lock Outfits", rlva.canAttachSharedFolder("Outfits"))
        assertTrue("Exact @attachover:Outfits=n must not lock child Outfits/Formal", rlva.canAttachSharedFolder("Outfits/Formal"))

        rlva.processCommand(collarId, "Collar", "@attachover:Outfits=y")
        assertTrue(rlva.canAttachSharedFolder("Outfits"))

        // Recursive @attachallover locks parent and children and clears independently.
        rlva.processCommand(collarId, "Collar", "@attachallover:Outfits=n")
        assertFalse(rlva.canAttachSharedFolder("Outfits"))
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal"))
        rlva.processCommand(collarId, "Collar", "@attach:Outfits=y")
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal"))
        rlva.processCommand(collarId, "Collar", "@attachallover:Outfits=y")
        assertTrue(rlva.canAttachSharedFolder("Outfits/Formal"))

        // Cross-object detach helpers ignore only excludedObjectIds.
        rlva.processCommand(collarId, "Collar", "@detach:neck=n,detachall:Outfits=n")
        assertTrue(rlva.canDetachPointExcluding("neck", setOf(collarId)))
        assertFalse(rlva.canDetachPointExcluding("neck", setOf(otherId)))
        assertTrue(rlva.canDetachSharedFolderExcluding("Outfits/Formal", setOf(collarId)))
        assertFalse(rlva.canDetachSharedFolderExcluding("Outfits/Formal", setOf(otherId)))

        rlva.processCommand(otherId, "Other", "@remattach:neck=n,detach:Outfits/Formal=n")
        assertFalse(rlva.canDetachPointExcluding("neck", setOf(collarId)))
        assertFalse(rlva.canDetachSharedFolderExcluding("Outfits/Formal", setOf(collarId)))
    }

    @Test
    fun `ui gates tplure exceptions fartouch camera limits setenv and setsphere work and stay opt-in`() {
        val rlva = RlvaEngine(enabled = false)
        val collarId = UUID.randomUUID()
        val trustedFriend = UUID.randomUUID()
        val stranger = UUID.randomUUID()

        // Strictly opt-in when disabled: commands are ignored and all gates allow access.
        rlva.processCommand(collarId, "Collar", "@showinv=n,showworldmap=n,tplure=n,fartouch:1.5=n,setenv=n,setsphere=n")
        assertTrue(rlva.canOpenInventory())
        assertTrue(rlva.canOpenWorldMap())
        assertTrue(rlva.canAcceptTeleportLure(stranger))
        assertNull(rlva.maxTouchDistanceMeters())
        assertTrue(rlva.canSetEnvironment())
        assertFalse(rlva.visionSphereState().active)

        // Enable RLVa and apply restrictions + per-UUID lure exception.
        rlva.enabled = true
        rlva.processCommand(
            collarId,
            "Collar",
            "@showinv=n,showworldmap=n,tplure=n,tplure:$trustedFriend=add,fartouch:1.5=n,camdistmin:2.0=n,camdistmax:5.0=n,setenv=n,setsphere=n,setsphere_distmin:1.0=force,setsphere_distmax:5.0=force,setsphere_valuemin:0.1=force,setsphere_valuemax:0.8=force,setsphere_tint:0.2/0.0/0.4=force",
        )
        assertFalse(rlva.canOpenInventory())
        assertFalse(rlva.canOpenWorldMap())
        assertFalse(rlva.canAcceptTeleportLure(stranger))
        assertTrue(rlva.canAcceptTeleportLure(trustedFriend))
        assertEquals(1.5f, rlva.maxTouchDistanceMeters() ?: -1f, 1e-3f)
        assertEquals(2.0f, rlva.minCameraDistanceMeters() ?: -1f, 1e-3f)
        assertEquals(5.0f, rlva.maxCameraDistanceMeters() ?: -1f, 1e-3f)
        assertFalse(rlva.canSetEnvironment())

        // CameraRig clamps orbit distance within [@camdistmin, @camdistmax].
        val rig = CameraRig()
        rig.applyDistanceLimits(rlva.minCameraDistanceMeters(), rlva.maxCameraDistanceMeters())
        assertEquals(5.0f, rig.distance, 1e-3f)
        rig.zoom(10f)
        assertEquals(5.0f, rig.distance, 1e-3f)
        rig.zoom(-10f)
        assertEquals(2.0f, rig.distance, 1e-3f)
        rig.snapToPreset(CameraSnapPreset.OVERHEAD, avatarYaw = 0f)
        assertEquals(5.0f, rig.distance, 1e-3f)

        // Vision sphere state computes distance-based vignette alpha.
        val sphere = rlva.visionSphereState()
        assertTrue(sphere.active)
        assertEquals(0.2f, sphere.tintRed, 1e-3f)
        assertEquals(0.4f, sphere.tintBlue, 1e-3f)
        assertEquals(0.1f, sphere.computeOverlayAlpha(1.0f), 1e-3f)
        assertEquals(0.45f, sphere.computeOverlayAlpha(3.0f), 1e-3f)
        assertEquals(0.8f, sphere.computeOverlayAlpha(5.0f), 1e-3f)

        // Clearing restores normal UI access, camera distance bounds, and unobstructed viewport.
        rlva.clearAll()
        assertTrue(rlva.canOpenInventory())
        assertTrue(rlva.canOpenWorldMap())
        assertTrue(rlva.canAcceptTeleportLure(stranger))
        assertNull(rlva.maxTouchDistanceMeters())
        assertNull(rlva.minCameraDistanceMeters())
        assertNull(rlva.maxCameraDistanceMeters())
        assertTrue(rlva.canSetEnvironment())
        assertFalse(rlva.visionSphereState().active)
        assertEquals(0f, rlva.visionSphereState().computeOverlayAlpha(5.0f), 1e-3f)

        rig.applyDistanceLimits(rlva.minCameraDistanceMeters(), rlva.maxCameraDistanceMeters())
        rig.snapToPreset(CameraSnapPreset.OVERHEAD, avatarYaw = 0f)
        assertEquals(CameraSnapPreset.OVERHEAD.distanceMeters, rig.distance, 1e-3f)
    }

    @Test
    fun `run and sit gates support alwaysrun temprun sitground bare sittp numeric sittp min distance and detach release`() {
        val rlva = RlvaEngine(enabled = false)
        val collarId = UUID.randomUUID()
        val cuffId = UUID.randomUUID()

        // Opt-in when disabled: commands are ignored and all run/sit gates allow access.
        rlva.processCommand(collarId, "Collar", "@alwaysrun=n,temprun=n,sitground=n,sittp=n")
        assertTrue(rlva.canAlwaysRun())
        assertTrue(rlva.canTempRun())
        assertTrue(rlva.canSitGround())
        assertNull(rlva.maxSitDistanceMeters())

        // Enable RLVa and apply bare @sittp (1.5 m default) + run/sitground locks.
        rlva.enabled = true
        rlva.processCommand(collarId, "Collar", "@alwaysrun=n,temprun=n,sitground=n,sittp=n")
        assertFalse(rlva.canAlwaysRun())
        assertFalse(rlva.canTempRun())
        assertFalse(rlva.canSitGround())
        assertEquals(1.5f, rlva.maxSitDistanceMeters() ?: -1f, 1e-3f)

        // Second object imposes a stricter numeric @sittp:0.8 -> minimum distance wins.
        rlva.processCommand(cuffId, "Cuff", "@sittp:0.8=n")
        assertEquals(0.8f, rlva.maxSitDistanceMeters() ?: -1f, 1e-3f)

        // A looser rule from the same object does not weaken the stricter limit.
        rlva.processCommand(cuffId, "Cuff", "@sittp:3.5=n")
        assertEquals(0.8f, rlva.maxSitDistanceMeters() ?: -1f, 1e-3f)

        // Detaching the cuff releases @sittp:0.8 and restores collar's 1.5 m bare @sittp limit.
        rlva.releaseObject(cuffId)
        assertEquals(1.5f, rlva.maxSitDistanceMeters() ?: -1f, 1e-3f)
        assertFalse(rlva.canAlwaysRun())
        assertFalse(rlva.canTempRun())
        assertFalse(rlva.canSitGround())

        // Detaching the collar clears all remaining restrictions.
        rlva.releaseObject(collarId)
        assertTrue(rlva.canAlwaysRun())
        assertTrue(rlva.canTempRun())
        assertTrue(rlva.canSitGround())
        assertNull(rlva.maxSitDistanceMeters())

        // Numeric @sittp alone (including 0 m) and negative values ignored.
        rlva.processCommand(collarId, "Collar", "@sittp:-2=n,sittp:2.5=n")
        assertEquals(2.5f, rlva.maxSitDistanceMeters() ?: -1f, 1e-3f)
        rlva.processCommand(cuffId, "Cuff", "@sittp:0=n")
        assertEquals(0f, rlva.maxSitDistanceMeters() ?: -1f, 1e-3f)
        rlva.clearAll()
        assertNull(rlva.maxSitDistanceMeters())
    }

    @Test
    fun `viewer session enforces fartouch tplure teleportHome and setenv gates end to end`(): Unit = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlva-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                // Wait for agent position so distance calculation has avatar coordinates.
                val pos = session.agentPosition.awaitStateValue(timeoutMs = 5_000L, what = "agent position") { it }
                val ownPos = floatArrayOf(pos.x, pos.y, pos.z)

                val collarId = UUID.randomUUID()
                val exemptSender = UUID.randomUUID()
                val blockedSender = UUID.randomUUID()

                session.setRlvaEnabled(true)
                session.rlva.processCommand(
                    collarId,
                    "Collar",
                    "@fartouch:1.5=n,tplure=n,tplure:$exemptSender=add,tploc=n,setenv=n,setsphere=n",
                )
                // Sync flows via setRlvaEnabled(true)
                session.setRlvaEnabled(true)
                assertTrue(session.rlvaVisionSphere.value.active)

                // 1. Touch beyond 1.5m is refused; touch within 1.0m succeeds.
                val farPos = Vec3(ownPos[0] + 5.0f, ownPos[1], ownPos[2])
                val nearPos = Vec3(ownPos[0] + 1.0f, ownPos[1], ownPos[2])
                assertFalse(session.touchObject(2L, 0, farPos, Vec3.ZERO, Vec3.ZERO))
                assertTrue(session.touchObject(2L, 0, nearPos, Vec3.ZERO, Vec3.ZERO))

                // 2. Non-exempt teleport lure is blocked (no TeleportLureRequest sent).
                // Seed each lure as a pending offer first: acceptOffer claims the
                // exact pending lure once (cec4eb79), so an unseeded lure is
                // dropped as a stale callback regardless of the RLVa gate.
                val luresBefore = grid.lureAccepted.size
                val blockedLure = PendingOffer.Lure(id = UUID.randomUUID(), fromName = "Stranger", text = "Come here", fromAgentId = blockedSender)
                session._offers.value = session._offers.value + blockedLure
                session.acceptOffer(blockedLure)
                delay(50)
                assertEquals(luresBefore, grid.lureAccepted.size)

                // Exempt sender's lure IS allowed.
                val exemptLure = PendingOffer.Lure(id = UUID.randomUUID(), fromName = "Trusted", text = "Come here", fromAgentId = exemptSender)
                session._offers.value = session._offers.value + exemptLure
                session.acceptOffer(exemptLure)
                grid.awaitCondition(timeoutMs = 3_000L, what = "exempt lure accepted") {
                    exemptLure.id in it.lureAccepted
                }

                // 3. teleportHome is blocked by @tploc=n.
                val homeBefore = grid.packetsReceived.count { it == Msg.TeleportLandmarkRequest }
                session.teleportHome()
                delay(50)
                assertEquals(homeBefore, grid.packetsReceived.count { it == Msg.TeleportLandmarkRequest })

                // 4. setFixedEnvironment is blocked by @setenv=n.
                session.setFixedEnvironment(Env.DEFAULT_SKY, Env.DEFAULT_WATER)
                assertEquals(EnvironmentSelection.REGION, session.environmentSelection.value)

                // 5. Clearing restrictions restores environment edits, far touch, and clears vision sphere.
                session.clearRlvaRestrictions()
                assertFalse(session.rlvaVisionSphere.value.active)
                assertTrue(session.touchObject(2L, 0, farPos, Vec3.ZERO, Vec3.ZERO))
                session.setFixedEnvironment(Env.DEFAULT_SKY, Env.DEFAULT_WATER)
                assertEquals(EnvironmentSelection.LOCAL, session.environmentSelection.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `viewer session hydrates unloaded RLV folders and COF on demand and syncs attach detach under global detach lock`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 50)
        val outfitsId = UUID(0, 51)
        val formalId = UUID(0, 52)
        val casualId = UUID(0, 53)
        val dotHiddenId = UUID(0, 54)

        val shirtId = UUID(10, 1)
        val cuffId = UUID(10, 2)
        val preWornLinkId = UUID(10, 90)
        val preWornCuffId = UUID(10, 3)
        val hiddenCollarId = UUID(10, 4)

        val grid = MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(formalId, outfitsId, "Formal", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(casualId, outfitsId, "Casual", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(dotHiddenId, rlvRootId, ".Private", typeDefault = -1),
            )
            extraFolderItems[formalId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shirtId,
                    parentId = formalId,
                    name = "Silk Shirt",
                    assetType = 5,
                    invType = 18,
                    assetId = UUID(20, 1),
                    flags = 4, // SHIRT
                ),
            )
            extraFolderItems[casualId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = cuffId,
                    parentId = casualId,
                    name = "Wrist Cuff",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(20, 2),
                ),
                MockGrid.MockInventoryItemSpec(
                    id = preWornCuffId,
                    parentId = casualId,
                    name = "Ankle Cuff",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(20, 3),
                ),
            )
            extraFolderItems[dotHiddenId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = hiddenCollarId,
                    parentId = dotHiddenId,
                    name = "Hidden Collar",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(20, 4),
                ),
            )
            // Current Outfit Folder starts with a link to preWornCuffId so @getinvworn sees a non-zero mask on fresh login.
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = preWornLinkId,
                    parentId = cofId,
                    name = "Ankle Cuff",
                    assetType = 24, // AT_LINK
                    invType = 6,
                    assetId = preWornCuffId,
                ),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-hydrate-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                // Verify folders and COF are NOT preloaded at login.
                assertTrue(session.inventory.value.loaded.isEmpty())
                assertTrue(grid.inventoryFolderRequests.isEmpty())

                session.setRlvaEnabled(true)
                val relayId = UUID.randomUUID()

                suspend fun awaitChannelReply(channel: Int, minCount: Int = 1): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel $channel") { g ->
                    val matches = g.chatMessagesWithChannel.filter { it.first == channel }
                    if (matches.size >= minCount) matches.last().second else null
                }

                // 1. @getinvworn on unloaded #RLV/Outfits hydrates Outfits, Formal, Casual, and COF, skipping .Private.
                grid.sendOwnerSay(relayId, "Relay", "@getinvworn:Outfits=101")
                val initialWornReply = awaitChannelReply(101)
                assertEquals("|02,Casual|20,Formal|10", initialWornReply)
                assertTrue(outfitsId in session.inventory.value.loaded)
                assertTrue(formalId in session.inventory.value.loaded)
                assertTrue(casualId in session.inventory.value.loaded)
                assertTrue(cofId in session.inventory.value.loaded)
                assertFalse("Dot-folder must never be fetched", dotHiddenId in grid.inventoryFolderRequests)

                // 2. Subsequent @getinvworn must NOT re-fetch already loaded folders.
                val fetchesBeforeSecondQuery = grid.inventoryFolderRequests.size
                grid.sendOwnerSay(relayId, "Relay", "@getinvworn:Outfits=102")
                assertEquals("|02,Casual|20,Formal|10", awaitChannelReply(102))
                assertEquals(fetchesBeforeSecondQuery, grid.inventoryFolderRequests.size)

                // 3. Serialized @attach + @getinvworn in arrival order equips wearable & attachment and updates COF links.
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/Formal=force,attach:Outfits/Casual=force,getinvworn:Outfits=103")
                assertEquals("|03,Casual|30,Formal|30", awaitChannelReply(103))
                val wornAfterAttach = session.wornItemIdsSnapshot()
                assertTrue(shirtId in wornAfterAttach)
                assertTrue(cuffId in wornAfterAttach)
                assertTrue(preWornCuffId in wornAfterAttach)
                val cofLinksAfterAttach = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertTrue(shirtId in cofLinksAfterAttach)
                assertTrue(cuffId in cofLinksAfterAttach)
                assertTrue(Msg.RezMultipleAttachmentsFromInv in grid.packetsReceived)

                // 4. Global @remattach=n must NOT block scripted @detach:Outfits/Casual=force when folder is unlocked.
                grid.sendOwnerSay(relayId, "Relay", "@remattach=n")
                delay(50)
                assertFalse("Manual detach must still be blocked by global @remattach=n", session.detachInventoryItem(cuffId))

                val detachesBefore = grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv }
                grid.sendOwnerSay(relayId, "Relay", "@detach:Outfits/Casual=force,getinvworn:Outfits=104")
                assertEquals("|02,Casual|10,Formal|30", awaitChannelReply(104))
                assertTrue(grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv } > detachesBefore)
                val wornAfterDetach = session.wornItemIdsSnapshot()
                assertFalse(cuffId in wornAfterDetach)
                assertFalse(preWornCuffId in wornAfterDetach)
                val cofLinksAfterDetach = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse(cuffId in cofLinksAfterDetach)
                assertFalse(preWornCuffId in cofLinksAfterDetach)

                // 5. Folder-level @detach:Outfits/Casual=n MUST block scripted folder detach,
                // while manual @sharedunwear=n blocks manual detach but allows scripted @detach:Outfits/Casual=force.
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/Casual=force,detach:Outfits/Casual=n,detach:Outfits/Casual=force,getinvworn:Outfits=105")
                assertEquals("|03,Casual|30,Formal|30", awaitChannelReply(105))
                assertTrue(cuffId in session.wornItemIdsSnapshot())

                grid.sendOwnerSay(relayId, "Relay", "@detach:Outfits/Casual=y,sharedunwear=n")
                delay(50)
                assertFalse("Manual detach must be blocked by @sharedunwear=n", session.detachInventoryItem(cuffId))

                grid.sendOwnerSay(relayId, "Relay", "@detach:Outfits/Casual=force,getinvworn:Outfits=106")
                assertEquals("|02,Casual|10,Formal|30", awaitChannelReply(106))
                assertFalse(cuffId in session.wornItemIdsSnapshot())
                assertFalse(preWornCuffId in session.wornItemIdsSnapshot())

                // 6. Manual @sharedwear=n blocks manual attach while allowing scripted @attach:Outfits/Casual=force.
                grid.sendOwnerSay(relayId, "Relay", "@remattach=y,sharedunwear=y,sharedwear=n")
                delay(50)
                val cuffItem = requireNotNull(session.inventory.value.findItem(cuffId))
                assertFalse("Manual attach must be blocked by @sharedwear=n", session.attachInventoryItem(cuffItem, attachmentPt = 0, add = true))

                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/Casual=force,getinvworn:Outfits=107")
                assertEquals("|03,Casual|30,Formal|30", awaitChannelReply(107))
                assertTrue(cuffId in session.wornItemIdsSnapshot())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `viewer session fails safely and replies best-effort when FetchInventoryDescendents2 fails`(): Unit = runBlocking {
        val rlvRootId = UUID(0, 60)
        val outfitsId = UUID(0, 61)

        val grid = MockGrid().apply {
            failInventoryFetch = true
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-fail-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.udpFolderFetchTimeoutMs = 200L
                session.connect(login)
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(relayId, "Relay", "@getinvworn:=201")

                val reply = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 201") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 201 }?.second
                }
                assertEquals("|00,Outfits|00", reply)
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `dropped UDP LinkInventoryItem replies do not stall RLVa getinvworn after shared attach`(): Unit = runBlocking {
        val cofId = UUID(0, 76)
        val rlvRootId = UUID(0, 80)
        val outfitsId = UUID(0, 81)
        val formalId = UUID(0, 82)
        val casualId = UUID(0, 83)

        val shirtId = UUID(12, 1)
        val cuffId = UUID(12, 2)

        val grid = MockGrid().apply {
            replyToLinkInventoryItem = false
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(formalId, outfitsId, "Formal", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(casualId, outfitsId, "Casual", typeDefault = -1),
            )
            extraFolderItems[formalId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shirtId,
                    parentId = formalId,
                    name = "Silk Shirt",
                    assetType = 5,
                    invType = 18,
                    assetId = UUID(22, 1),
                    flags = 4,
                ),
            )
            extraFolderItems[casualId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = cuffId,
                    parentId = casualId,
                    name = "Wrist Cuff",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(22, 2),
                ),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-drop-link-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/Formal=force,attach:Outfits/Casual=force,getinvworn:Outfits=107")

                val reply = grid.awaitState(timeoutMs = 4_000L, what = "reply on channel 107") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 107 }?.second
                }
                assertEquals("|03,Casual|30,Formal|30", reply)
                val worn = session.wornItemIdsSnapshot()
                assertTrue(shirtId in worn)
                assertTrue(cuffId in worn)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    private fun decodeAgentIsNowWearing(body: ByteArray): List<Pair<UUID, Int>> {
        val r = WireReader(body)
        r.uuid() // AgentID
        r.uuid() // SessionID
        val count = r.u8()
        return List(count) { r.uuid() to r.u8() }
    }

    @Test
    fun `shared attach prefetches AT_LINK targets for linked shape and zero-flag clothing without opening source folders`(): Unit = runBlocking {
        val cofId = UUID(0, 90)
        val bodyPartsId = UUID(0, 91)
        val clothingId = UUID(0, 92)
        val rlvRootId = UUID(0, 93)
        val outfitsId = UUID(0, 94)
        val linkedOutfitId = UUID(0, 95)

        val shapeId = UUID(30, 1)
        val shapeAssetId = UUID(31, 1)
        val shapeLinkId = UUID(32, 1)
        val shirtId = UUID(30, 2)
        val shirtAssetId = UUID(31, 2)
        val shirtLinkId = UUID(32, 2)

        val wornPackets = java.util.concurrent.CopyOnWriteArrayList<List<Pair<UUID, Int>>>()
        val grid = MockGrid().apply {
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.AgentIsNowWearing) {
                    wornPackets += decodeAgentIsNowWearing(pkt.body)
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(bodyPartsId, MockGrid.INV_ROOT, "Body Parts", typeDefault = 13),
                MockGrid.MockInventoryFolderSpec(clothingId, MockGrid.INV_ROOT, "Clothing", typeDefault = 5),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(linkedOutfitId, outfitsId, "LinkedOutfit", typeDefault = -1),
            )
            // Real targets live in unloaded Body Parts & Clothing folders.
            extraFolderItems[bodyPartsId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shapeId,
                    parentId = bodyPartsId,
                    name = "Custom Shape",
                    assetType = 13,
                    invType = 18,
                    assetId = shapeAssetId,
                    flags = 0, // SHAPE
                ),
            )
            extraFolderItems[clothingId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shirtId,
                    parentId = clothingId,
                    name = "Zero-Flag Shirt",
                    assetType = 5,
                    invType = 18,
                    assetId = shirtAssetId,
                    flags = 4, // SHIRT
                ),
            )
            // #RLV/Outfits/LinkedOutfit contains AT_LINK items with flags == 0 (standard AISv3 link shape).
            extraFolderItems[linkedOutfitId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shapeLinkId,
                    parentId = linkedOutfitId,
                    name = "Custom Shape",
                    assetType = 24,
                    invType = 18,
                    assetId = shapeId,
                    flags = 0,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = shirtLinkId,
                    parentId = linkedOutfitId,
                    name = "Zero-Flag Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = shirtId,
                    flags = 0,
                ),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-linked-wearable-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/LinkedOutfit=force,getinvworn:Outfits=110")
                val reply = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 110") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 110 }?.second
                }
                assertTrue("Expected LinkedOutfit worn in getinvworn reply: $reply", reply.contains("LinkedOutfit|30"))

                // FetchInventory2 must fetch both target items without opening Body Parts or Clothing folders.
                assertTrue("Shape target must be fetched via FetchInventory2", shapeId in grid.inventoryItemRequests)
                assertTrue("Shirt target must be fetched via FetchInventory2", shirtId in grid.inventoryItemRequests)
                assertFalse("Body Parts folder must remain unopened", bodyPartsId in grid.inventoryFolderRequests)
                assertFalse("Clothing folder must remain unopened", clothingId in grid.inventoryFolderRequests)

                // Worn wearables must hold target item and asset UUIDs, never link UUIDs or NULL_UUID.
                val wornShape = session.wornWearables.value[WearableType.SHAPE]?.singleOrNull()
                val wornShirt = session.wornWearables.value[WearableType.SHIRT]?.singleOrNull()
                assertNotNull("Linked shape must be equipped", wornShape)
                assertNotNull("Zero-flag clothing link must be equipped", wornShirt)
                assertEquals(shapeId, wornShape!!.itemId)
                assertEquals(shapeAssetId, wornShape.assetId)
                assertEquals(shirtId, wornShirt!!.itemId)
                assertEquals(shirtAssetId, wornShirt.assetId)

                // Outbound packet must be AgentIsNowWearing (never AgentWearablesUpdate) with target IDs.
                assertFalse("Client must never send outbound AgentWearablesUpdate", Msg.AgentWearablesUpdate in grid.packetsReceived)
                assertTrue("AgentIsNowWearing must be sent", wornPackets.isNotEmpty())
                val lastWorn = wornPackets.last()
                assertTrue(shapeId to WearableType.SHAPE.code in lastWorn)
                assertTrue(shirtId to WearableType.SHIRT.code in lastWorn)
                assertFalse(lastWorn.any { (id, _) -> id == shapeLinkId || id == shirtLinkId })
                assertFalse(lastWorn.any { (id, code) -> id == Messages.NULL_UUID && (code == WearableType.SHAPE.code || code == WearableType.SHIRT.code) })

                // COF must contain links targeting the resolved items.
                val cofTargets = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertTrue(shapeId in cofTargets)
                assertTrue(shirtId in cofTargets)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shared attach skips broken wearable links without corrupting worn wearables or sending NULL_UUID`(): Unit = runBlocking {
        val cofId = UUID(0, 100)
        val clothingId = UUID(0, 101)
        val rlvRootId = UUID(0, 102)
        val outfitsId = UUID(0, 103)
        val brokenOutfitId = UUID(0, 104)

        val missingShirtId = UUID(35, 1)
        val brokenShirtLinkId = UUID(36, 1)
        val missingShapeId = UUID(35, 2)
        val brokenShapeLinkId = UUID(36, 2)
        val validJacketId = UUID(35, 3)
        val validJacketAssetId = UUID(37, 3)
        val validJacketLinkId = UUID(36, 3)

        val wornPackets = java.util.concurrent.CopyOnWriteArrayList<List<Pair<UUID, Int>>>()
        val grid = MockGrid().apply {
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.AgentIsNowWearing) {
                    wornPackets += decodeAgentIsNowWearing(pkt.body)
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(clothingId, MockGrid.INV_ROOT, "Clothing", typeDefault = 5),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(brokenOutfitId, outfitsId, "BrokenOutfit", typeDefault = -1),
            )
            extraFolderItems[clothingId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = validJacketId,
                    parentId = clothingId,
                    name = "Valid Jacket",
                    assetType = 5,
                    invType = 18,
                    assetId = validJacketAssetId,
                    flags = WearableType.JACKET.code,
                ),
            )
            extraFolderItems[brokenOutfitId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = brokenShirtLinkId,
                    parentId = brokenOutfitId,
                    name = "Deleted Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = missingShirtId,
                    flags = WearableType.SHIRT.code,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = brokenShapeLinkId,
                    parentId = brokenOutfitId,
                    name = "Deleted Shape",
                    assetType = 24,
                    invType = 18,
                    assetId = missingShapeId,
                    flags = 0,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = validJacketLinkId,
                    parentId = brokenOutfitId,
                    name = "Valid Jacket",
                    assetType = 24,
                    invType = 18,
                    assetId = validJacketId,
                    flags = WearableType.JACKET.code,
                ),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-broken-link-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/BrokenOutfit=force,getinvworn:Outfits=111")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 111") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 111 }?.second
                }

                // Valid jacket equips cleanly; broken links are skipped.
                val wornJacket = session.wornWearables.value[WearableType.JACKET]?.singleOrNull()
                assertNotNull("Valid linked jacket must equip", wornJacket)
                assertEquals(validJacketId, wornJacket!!.itemId)
                assertEquals(validJacketAssetId, wornJacket.assetId)
                assertNull("Broken shirt link must not equip", session.wornWearables.value[WearableType.SHIRT])
                assertNull("Broken shape link must not equip", session.wornWearables.value[WearableType.SHAPE])

                val allWorn = session.wornWearables.value.values.flatten()
                assertFalse("No worn wearable may have NULL_UUID assetId", allWorn.any { it.assetId == Messages.NULL_UUID })
                assertFalse("No link UUID may enter wornWearables", allWorn.any { it.itemId == brokenShirtLinkId || it.itemId == brokenShapeLinkId })

                assertTrue("AgentIsNowWearing must be sent for valid jacket", wornPackets.isNotEmpty())
                val lastWorn = wornPackets.last()
                assertEquals(
                    listOf(validJacketId to WearableType.JACKET.code),
                    lastWorn.filter { (id, _) -> id != Messages.NULL_UUID },
                )
                assertFalse(lastWorn.any { (id, _) -> id == missingShirtId || id == brokenShirtLinkId || id == missingShapeId || id == brokenShapeLinkId })

                val cofTargets = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertTrue(validJacketId in cofTargets)
                assertFalse(missingShirtId in cofTargets)
                assertFalse(missingShapeId in cofTargets)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shared attachover persists COF wearable layer order descriptions and preserves stack order`(): Unit = runBlocking {
        val cofId = UUID(0, 110)
        val clothingId = UUID(0, 111)
        val rlvRootId = UUID(0, 112)
        val outfitsId = UUID(0, 113)
        val layerTwoId = UUID(0, 114)
        val layerThreeId = UUID(0, 115)

        val tattoo1Id = UUID(40, 1)
        val tattoo1AssetId = UUID(41, 1)
        val tattoo1CofLinkId = UUID(42, 1)
        val tattoo2Id = UUID(40, 2)
        val tattoo2AssetId = UUID(41, 2)
        val tattoo2LinkId = UUID(42, 2)
        val tattoo3Id = UUID(40, 3)
        val tattoo3AssetId = UUID(41, 3)
        val tattoo3LinkId = UUID(42, 3)

        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(clothingId, MockGrid.INV_ROOT, "Clothing", typeDefault = 5),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(layerTwoId, outfitsId, "LayerTwo", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(layerThreeId, outfitsId, "LayerThree", typeDefault = -1),
            )
            extraFolderItems[clothingId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = tattoo1Id,
                    parentId = clothingId,
                    name = "Base Tattoo",
                    assetType = 5,
                    invType = 18,
                    assetId = tattoo1AssetId,
                    flags = WearableType.TATTOO.code,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = tattoo2Id,
                    parentId = clothingId,
                    name = "Mid Tattoo",
                    assetType = 5,
                    invType = 18,
                    assetId = tattoo2AssetId,
                    flags = WearableType.TATTOO.code,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = tattoo3Id,
                    parentId = clothingId,
                    name = "Top Tattoo",
                    assetType = 5,
                    invType = 18,
                    assetId = tattoo3AssetId,
                    flags = WearableType.TATTOO.code,
                ),
            )
            // COF starts with base tattoo link lacking an @1400 order description.
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = tattoo1CofLinkId,
                    parentId = cofId,
                    name = "Base Tattoo",
                    assetType = 24,
                    invType = 18,
                    assetId = tattoo1Id,
                    flags = WearableType.TATTOO.code,
                    desc = "",
                ),
            )
            extraFolderItems[layerTwoId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = tattoo2LinkId,
                    parentId = layerTwoId,
                    name = "Mid Tattoo",
                    assetType = 24,
                    invType = 18,
                    assetId = tattoo2Id,
                    flags = 0,
                ),
            )
            extraFolderItems[layerThreeId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = tattoo3LinkId,
                    parentId = layerThreeId,
                    name = "Top Tattoo",
                    assetType = 24,
                    invType = 18,
                    assetId = tattoo3Id,
                    flags = 0,
                ),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-stack-order-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                // Deliver initial server wearables containing the base tattoo layer.
                grid.sendAgentWearablesUpdate(
                    listOf(WornWearable(WearableType.TATTOO, tattoo1Id, tattoo1AssetId, "Base Tattoo")),
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "initial tattoo wearable synced") {
                    session.wornWearables.value[WearableType.TATTOO]?.takeIf { it.size == 1 }
                }
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(
                    relayId,
                    "Relay",
                    "@attachover:Outfits/LayerTwo=force,attachallover:Outfits/LayerThree=force,getinvworn:Outfits=112",
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 112") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 112 }?.second
                }

                val stacked = session.wornWearables.value[WearableType.TATTOO].orEmpty()
                assertEquals(listOf(tattoo1Id, tattoo2Id, tattoo3Id), stacked.map { it.itemId })

                // COF links in local inventory must carry @1400, @1401, @1402 descriptions.
                val cofItems = session.inventory.value.items[cofId].orEmpty()
                val descByTarget = cofItems.associate { it.assetId to it.description }
                assertEquals("@1400", descByTarget[tattoo1Id])
                assertEquals("@1401", descByTarget[tattoo2Id])
                assertEquals("@1402", descByTarget[tattoo3Id])

                // Server-side COF items must also have received the updated layer order descriptions.
                val serverCofDescByTarget = grid.extraFolderItems[cofId].orEmpty().associate { it.assetId to it.desc }
                assertEquals("@1400", serverCofDescByTarget[tattoo1Id])
                assertEquals("@1401", serverCofDescByTarget[tattoo2Id])
                assertEquals("@1402", serverCofDescByTarget[tattoo3Id])

                // Reconciling reversed wearables with COF restores exact stack order (simulating relogin).
                val reversed = mapOf(WearableType.TATTOO to stacked.reversed())
                val reconciled = WearableLayerOrderPlanner.reconcileWithCof(
                    wornWearables = reversed,
                    cofItems = cofItems,
                    resolveTargetId = { entry -> session.inventory.value.linkTargetId(entry) },
                )
                assertEquals(
                    listOf(tattoo1Id, tattoo2Id, tattoo3Id),
                    reconciled[WearableType.TATTOO].orEmpty().map { it.itemId },
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shared attach before AgentWearablesUpdate waits for sync and fails closed on timeout`(): Unit = runBlocking {
        val cofId = UUID(0, 120)
        val rlvRootId = UUID(0, 121)
        val outfitsId = UUID(0, 122)
        val formalId = UUID(0, 123)

        val existingShapeId = UUID(50, 1)
        val existingShapeAssetId = UUID(51, 1)
        val shirtId = UUID(50, 2)
        val shirtAssetId = UUID(51, 2)

        val wornPackets = java.util.concurrent.CopyOnWriteArrayList<List<Pair<UUID, Int>>>()
        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.AgentIsNowWearing) {
                    wornPackets += decodeAgentIsNowWearing(pkt.body)
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(formalId, outfitsId, "Formal", typeDefault = -1),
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
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-presync-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.rlvaWearablesSyncTimeoutMs = 150L
                session.connect(login)
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()

                // 1. Before AgentWearablesUpdate arrives, @attach must time out and fail closed without sending AgentIsNowWearing.
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/Formal=force,getinvworn:Outfits=113")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 113") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 113 }?.second
                }
                assertTrue("AgentIsNowWearing must not be sent before initial wearable sync", wornPackets.isEmpty())
                assertTrue("Worn wearables must remain empty when sync timed out", session.wornWearables.value.isEmpty())

                // 2. When AgentWearablesUpdate arrives during the wait window, @attach proceeds and preserves server wearables.
                session.rlvaWearablesSyncTimeoutMs = 3_000L
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/Formal=force,getinvworn:Outfits=114")
                grid.sendAgentWearablesUpdate(
                    listOf(WornWearable(WearableType.SHAPE, existingShapeId, existingShapeAssetId, "Existing Shape")),
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 114") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 114 }?.second
                }

                assertEquals(existingShapeId, session.wornWearables.value[WearableType.SHAPE]?.singleOrNull()?.itemId)
                assertEquals(shirtId, session.wornWearables.value[WearableType.SHIRT]?.singleOrNull()?.itemId)
                assertTrue("AgentIsNowWearing must be sent after sync completes", wornPackets.isNotEmpty())
                val lastWorn = wornPackets.last()
                assertTrue("Existing shape must be preserved in AgentIsNowWearing", existingShapeId to WearableType.SHAPE.code in lastWorn)
                assertTrue("Attached shirt must be included in AgentIsNowWearing", shirtId to WearableType.SHIRT.code in lastWorn)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `viewer session blocks manual teleports and lures while seated under unsit restriction but allows force teleport`(): Unit = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlva-unsit-tp-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                val _ = session.agentPosition.awaitStateValue(timeoutMs = 5_000L, what = "agent position") { it }
                val regionHandle = session.region.awaitStateValue(timeoutMs = 5_000L, what = "region handle") {
                    it?.handle?.takeIf { h -> h != 0L }
                }

                // Populate backStack with an unseated teleport so teleportBack() has a target.
                val handshakesBeforeInitialTp = grid.packetsReceived.count { it == Msg.RegionHandshakeReply }
                assertTrue(session.teleportLocal(100f, 100f, 30f))
                grid.awaitCondition(timeoutMs = 5_000L, what = "initial unseated teleport completed") {
                    it.packetsReceived.count { p -> p == Msg.TeleportLocationRequest } >= 1 &&
                        it.packetsReceived.count { p -> p == Msg.RegionHandshakeReply } > handshakesBeforeInitialTp
                }
                assertTrue(session.teleportHistory.value.backStack.isNotEmpty())
                val _ = session.teleportSession.awaitState(timeoutMs = 5_000L, what = "initial teleport settled") { it == null }

                val notices = java.util.concurrent.CopyOnWriteArrayList<ViewerNotice>()
                val noticeCollector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.collect { notices += it }
                }
                try {
                    // Sit down and activate @unsit=n without blocking tploc/tplm/tplure.
                    // Even if a teleport handoff were still in flight, sitOnGround() latches seated
                    // synchronously and the arrival reset queues the re-sit for arrival (af0bbf0511).
                    // We also await MockGrid confirmation and session.isSeated so both sides are settled.
                    assertTrue(session.sitOnGround())
                    grid.awaitCondition(timeoutMs = 5_000L, what = "ground sit confirmed by MockGrid") { it.groundSeated }
                    val _ = session.isSeated.awaitStateValue(timeoutMs = 5_000L, what = "seated") {
                        if (it) it else null
                    }
                    val collarId = UUID.randomUUID()
                    session.setRlvaEnabled(true)
                    session.rlva.processCommand(collarId, "Collar", "@unsit=n")
                    assertFalse(session.rlva.canUnsit())
                    assertTrue(session.rlva.canTeleportLocation())
                    assertTrue(session.rlva.canTeleportLandmark())
                    assertTrue(session.rlva.canAcceptTeleportLure())

                    val locBeforeBack = grid.packetsReceived.count { it == Msg.TeleportLocationRequest }
                    val historyBeforeBack = session.teleportHistory.value
                    notices.clear()
                    assertFalse(session.teleportBack())
                    delay(50)
                    assertEquals(locBeforeBack, grid.packetsReceived.count { it == Msg.TeleportLocationRequest })
                    assertEquals(historyBeforeBack, session.teleportHistory.value)
                    assertEquals(
                        1,
                        notices.filterIsInstance<ViewerNotice.Error>()
                            .count { it.text == "Teleporting while seated is restricted by RLVa" },
                    )

                    // Release @unsit=n, stand up, and navigate back once so forwardStack is populated.
                    session.rlva.releaseObject(collarId)
                    assertTrue(session.standUp())
                    val _ = session.isSeated.awaitStateValue(timeoutMs = 5_000L, what = "standing") {
                        if (!it) true else null
                    }
                    assertTrue(session.teleportBack())
                    grid.awaitCondition(timeoutMs = 3_000L, what = "unseated teleportBack delivered") {
                        it.packetsReceived.count { p -> p == Msg.TeleportLocationRequest } > locBeforeBack
                    }
                    assertTrue(session.teleportHistory.value.forwardStack.isNotEmpty())

                    // Sit down again and re-enable @unsit=n to test teleportForward() and every remaining manual teleport path.
                    assertTrue(session.sitOnGround())
                    // Await both MockGrid confirmation and seated state for the same arrival-reset reason as above.
                    grid.awaitCondition(timeoutMs = 5_000L, what = "second ground sit confirmed by MockGrid") { it.groundSeated }
                    val _ = session.isSeated.awaitStateValue(timeoutMs = 5_000L, what = "seated") {
                        if (it) it else null
                    }
                    session.rlva.processCommand(collarId, "Collar", "@unsit=n")
                    assertFalse(session.rlva.canUnsit())

                    val locBefore = grid.packetsReceived.count { it == Msg.TeleportLocationRequest }
                    val lmBefore = grid.packetsReceived.count { it == Msg.TeleportLandmarkRequest }
                    val lurePacketsBefore = grid.packetsReceived.count { it == Msg.TeleportLureRequest }
                    val luresBefore = grid.lureAccepted.size
                    val historyBefore = session.teleportHistory.value
                    notices.clear()

                    // Every manual teleport entry point and lure acceptance must be blocked while seated under @unsit=n.
                    assertFalse(session.teleportLocal(120f, 120f, 30f))
                    assertFalse(session.teleportByRegionHandle(regionHandle + 1L, 128f, 128f, 30f))
                    session.teleportToLandmark(UUID.randomUUID(), "Blocked Landmark")
                    session.teleportHome()
                    assertFalse(session.teleportForward())
                    assertFalse(
                        session.teleportToHistoryEntry(
                            TeleportHistoryEntry("Mock", regionHandle, 120f, 120f, 30f, System.currentTimeMillis()),
                        ),
                    )
                    session.teleport("OtherRegion", 128f, 128f, 30f)
                    assertFalse(session.teleportToParcel(UUID.randomUUID()))
                    assertFalse(
                        session.teleportToParcel(
                            GroupParcelInfo(
                                ownerId = UUID.randomUUID(),
                                name = "Blocked Parcel",
                                globalX = 256000f + 64f,
                                globalY = 256000f + 64f,
                                globalZ = 30f,
                                simName = "OtherRegion",
                                parcelId = Messages.NULL_UUID,
                            ),
                        ),
                    )
                    // Seed as pending so the seated gate (not the claim-once
                    // guard) is what blocks it; see exempt-lure test note.
                    val blockedLure = PendingOffer.Lure(
                        id = UUID.randomUUID(),
                        fromName = "Friend",
                        text = "Come here",
                        fromAgentId = UUID.randomUUID(),
                    )
                    session._offers.value = session._offers.value + blockedLure
                    session.acceptOffer(blockedLure)

                    delay(100)
                    assertEquals(locBefore, grid.packetsReceived.count { it == Msg.TeleportLocationRequest })
                    assertEquals(lmBefore, grid.packetsReceived.count { it == Msg.TeleportLandmarkRequest })
                    assertEquals(lurePacketsBefore, grid.packetsReceived.count { it == Msg.TeleportLureRequest })
                    assertEquals(luresBefore, grid.lureAccepted.size)
                    assertEquals(historyBefore, session.teleportHistory.value)
                    assertNull(session.teleportSession.value)

                    val expectedError = "Teleporting while seated is restricted by RLVa"
                    val seatedErrors = notices.filterIsInstance<ViewerNotice.Error>().filter { it.text == expectedError }
                    assertEquals(10, seatedErrors.size)

                    // Scripted RLVa ForceTeleport (@tpto:...=force) must still execute while seated under @unsit=n.
                    // @tpto takes GLOBAL meters (see RlvaConventionTest): derive them from the
                    // current region handle so the target is local (150, 150, 35) in this region.
                    // Bare local coords decode to region handle 0 and are dropped.
                    val forceGlobalX = (regionHandle ushr 32) + 150L
                    val forceGlobalY = (regionHandle and 0xFFFFFFFFL) + 150L
                    grid.sendOwnerSay(collarId, "Collar", "@tpto:$forceGlobalX/$forceGlobalY/35=force")
                    grid.awaitCondition(timeoutMs = 3_000L, what = "ForceTeleport allowed while seated under @unsit=n") {
                        it.packetsReceived.count { p -> p == Msg.TeleportLocationRequest } > locBefore
                    }

                    // Stand up (after releasing @unsit=n), then re-apply @unsit=n while unseated: manual teleports and lures remain allowed.
                    session.rlva.releaseObject(collarId)
                    assertTrue(session.standUp())
                    val _ = session.isSeated.awaitStateValue(timeoutMs = 5_000L, what = "standing") {
                        if (!it) true else null
                    }
                    session.rlva.processCommand(collarId, "Collar", "@unsit=n")
                    assertFalse(session.rlva.canUnsit())

                    val locBeforeUnseated = grid.packetsReceived.count { it == Msg.TeleportLocationRequest }
                    assertTrue(session.teleportLocal(140f, 140f, 30f))
                    grid.awaitCondition(timeoutMs = 3_000L, what = "unseated teleportLocal allowed under @unsit=n") {
                        it.packetsReceived.count { p -> p == Msg.TeleportLocationRequest } > locBeforeUnseated
                    }

                    // Clear in-flight state from MockGrid's silent TeleportLocationRequest so acceptOffer(Lure) does not block in settleChildren().
                    session.cancelTeleportSession()
                    val allowedLure = PendingOffer.Lure(
                        id = UUID.randomUUID(),
                        fromName = "Friend",
                        text = "Come here",
                        fromAgentId = UUID.randomUUID(),
                    )
                    session._offers.value = session._offers.value + allowedLure
                    session.acceptOffer(allowedLure)
                    grid.awaitCondition(timeoutMs = 3_000L, what = "unseated lure allowed under @unsit=n") {
                        allowedLure.id in it.lureAccepted
                    }
                } finally {
                    noticeCollector.cancel()
                }

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    private fun decodeRezSingleAttachmentFromInv(body: ByteArray): Pair<UUID, Int> {
        val r = WireReader(body)
        r.uuid() // AgentID
        r.uuid() // SessionID
        val itemId = r.uuid()
        r.uuid() // OwnerID
        val attachmentPt = r.u8()
        return itemId to attachmentPt
    }

    private fun decodeRezMultipleAttachmentsFromInv(body: ByteArray): Pair<Boolean, List<Pair<UUID, Int>>> {
        val r = WireReader(body)
        r.uuid() // AgentID
        r.uuid() // SessionID
        r.uuid() // CompoundMsgID
        r.u8() // TotalObjects
        val firstDetachAll = r.bool()
        val count = r.u8()
        val items = List(count) {
            val itemId = r.uuid()
            r.uuid() // OwnerID
            val attachmentPt = r.u8()
            r.u32() // ItemFlags
            r.u32() // GroupMask
            r.u32() // EveryoneMask
            r.u32() // NextOwnerMask
            r.str1() // Name
            r.str1() // Description
            itemId to attachmentPt
        }
        return firstDetachAll to items
    }

    @Test
    fun `shared attach and attachall preserve stacked wearables in order and sync COF without clobbering unrelated slots`(): Unit = runBlocking {
        val cofId = UUID(0, 130)
        val rlvRootId = UUID(0, 131)
        val outfitsId = UUID(0, 132)
        val formalId = UUID(0, 133)
        val extrasId = UUID(0, 134)

        val priorShapeId = UUID(60, 1)
        val priorShapeAssetId = UUID(61, 1)
        val priorPantsId = UUID(60, 2)
        val priorPantsAssetId = UUID(61, 2)
        val priorTattooId = UUID(60, 3)
        val priorTattooAssetId = UUID(61, 3)
        val priorShirtId = UUID(60, 4)
        val priorShirtAssetId = UUID(61, 4)

        val tattoo1Id = UUID(60, 10)
        val tattoo1AssetId = UUID(61, 10)
        val tattoo2Id = UUID(60, 11)
        val tattoo2AssetId = UUID(61, 11)
        val shirt1Id = UUID(60, 12)
        val shirt1AssetId = UUID(61, 12)
        val shirt2Id = UUID(60, 13)
        val shirt2AssetId = UUID(61, 13)
        val tattoo3Id = UUID(60, 14)
        val tattoo3AssetId = UUID(61, 14)

        val wornPackets = java.util.concurrent.CopyOnWriteArrayList<List<Pair<UUID, Int>>>()
        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.AgentIsNowWearing) {
                    wornPackets += decodeAgentIsNowWearing(pkt.body)
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(formalId, outfitsId, "Formal", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(extrasId, formalId, "Extras", typeDefault = -1),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(62, 1), cofId, "Base Shape", assetType = 24, invType = 18, assetId = priorShapeId, flags = WearableType.SHAPE.code),
                MockGrid.MockInventoryItemSpec(UUID(62, 2), cofId, "Base Pants", assetType = 24, invType = 18, assetId = priorPantsId, flags = WearableType.PANTS.code),
                MockGrid.MockInventoryItemSpec(UUID(62, 3), cofId, "Old Tattoo", assetType = 24, invType = 18, assetId = priorTattooId, flags = WearableType.TATTOO.code),
                MockGrid.MockInventoryItemSpec(UUID(62, 4), cofId, "Old Shirt", assetType = 24, invType = 18, assetId = priorShirtId, flags = WearableType.SHIRT.code),
            )
            // Intentional out-of-order entries with @1401 / @1400 descriptions to verify WearableLayerOrderCodec ordering.
            extraFolderItems[formalId] = listOf(
                MockGrid.MockInventoryItemSpec(tattoo2Id, formalId, "Tattoo Top", assetType = 5, invType = 18, assetId = tattoo2AssetId, flags = WearableType.TATTOO.code, desc = "@1401"),
                MockGrid.MockInventoryItemSpec(tattoo1Id, formalId, "Tattoo Base", assetType = 5, invType = 18, assetId = tattoo1AssetId, flags = WearableType.TATTOO.code, desc = "@1400"),
                MockGrid.MockInventoryItemSpec(shirt1Id, formalId, "Shirt Under", assetType = 5, invType = 18, assetId = shirt1AssetId, flags = WearableType.SHIRT.code, desc = "@400"),
                MockGrid.MockInventoryItemSpec(shirt2Id, formalId, "Shirt Over", assetType = 5, invType = 18, assetId = shirt2AssetId, flags = WearableType.SHIRT.code, desc = "@401"),
            )
            extraFolderItems[extrasId] = listOf(
                MockGrid.MockInventoryItemSpec(tattoo3Id, extrasId, "Tattoo Accent", assetType = 5, invType = 18, assetId = tattoo3AssetId, flags = WearableType.TATTOO.code, desc = "@1402"),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-stacked-wearables-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                grid.sendAgentWearablesUpdate(
                    listOf(
                        WornWearable(WearableType.SHAPE, priorShapeId, priorShapeAssetId, "Base Shape"),
                        WornWearable(WearableType.PANTS, priorPantsId, priorPantsAssetId, "Base Pants"),
                        WornWearable(WearableType.TATTOO, priorTattooId, priorTattooAssetId, "Old Tattoo"),
                        WornWearable(WearableType.SHIRT, priorShirtId, priorShirtAssetId, "Old Shirt"),
                    ),
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "initial wearables synced") {
                    session.wornWearables.value[WearableType.SHIRT]?.takeIf { it.size == 1 }
                }
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                // 1. @attach:Outfits/Formal=force clears prior tattoo & shirt once, wears both tattoo and both shirt layers in order, leaves shape & pants untouched.
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/Formal=force,getinvworn:Outfits=120")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 120") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 120 }?.second
                }

                assertEquals(
                    listOf(tattoo1Id, tattoo2Id),
                    session.wornWearables.value[WearableType.TATTOO].orEmpty().map { it.itemId },
                )
                assertEquals(
                    listOf(shirt1Id, shirt2Id),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )
                assertEquals(listOf(priorShapeId), session.wornWearables.value[WearableType.SHAPE].orEmpty().map { it.itemId })
                assertEquals(listOf(priorPantsId), session.wornWearables.value[WearableType.PANTS].orEmpty().map { it.itemId })

                val lastWornAttach = wornPackets.last()
                assertEquals(
                    listOf(tattoo1Id, tattoo2Id),
                    lastWornAttach.filter { (_, code) -> code == WearableType.TATTOO.code }.map { it.first },
                )
                assertEquals(
                    listOf(shirt1Id, shirt2Id),
                    lastWornAttach.filter { (_, code) -> code == WearableType.SHIRT.code }.map { it.first },
                )

                val cofTargetsAfterAttach = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertEquals(setOf(priorShapeId, priorPantsId, tattoo1Id, tattoo2Id, shirt1Id, shirt2Id), cofTargetsAfterAttach)
                assertFalse("Prior tattoo must be removed from COF", priorTattooId in cofTargetsAfterAttach)
                assertFalse("Prior shirt must be removed from COF", priorShirtId in cofTargetsAfterAttach)

                // 2. @attachall:Outfits/Formal=force recursively wears all 3 tattoo layers and both shirt layers in order.
                grid.sendOwnerSay(relayId, "Relay", "@attachall:Outfits/Formal=force,getinvworn:Outfits=121")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 121") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 121 }?.second
                }

                assertEquals(
                    listOf(tattoo1Id, tattoo2Id, tattoo3Id),
                    session.wornWearables.value[WearableType.TATTOO].orEmpty().map { it.itemId },
                )
                assertEquals(
                    listOf(shirt1Id, shirt2Id),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )
                val lastWornAttachAll = wornPackets.last()
                assertEquals(
                    listOf(tattoo1Id, tattoo2Id, tattoo3Id),
                    lastWornAttachAll.filter { (_, code) -> code == WearableType.TATTOO.code }.map { it.first },
                )
                val cofTargetsAfterAttachAll = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertEquals(
                    setOf(priorShapeId, priorPantsId, tattoo1Id, tattoo2Id, tattoo3Id, shirt1Id, shirt2Id),
                    cofTargetsAfterAttachAll,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shared attachall with conflicting single-layer wearables wears only final item and avoids orphan COF links`(): Unit = runBlocking {
        val cofId = UUID(0, 140)
        val rlvRootId = UUID(0, 141)
        val outfitsId = UUID(0, 142)
        val alphaId = UUID(0, 143)
        val betaId = UUID(0, 144)

        val priorShapeId = UUID(65, 1)
        val priorShapeAssetId = UUID(66, 1)
        val shape1Id = UUID(65, 2)
        val shape1AssetId = UUID(66, 2)
        val shape2Id = UUID(65, 3)
        val shape2AssetId = UUID(66, 3)

        val wornPackets = java.util.concurrent.CopyOnWriteArrayList<List<Pair<UUID, Int>>>()
        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.AgentIsNowWearing) {
                    wornPackets += decodeAgentIsNowWearing(pkt.body)
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(alphaId, outfitsId, "A_First", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(betaId, outfitsId, "B_Second", typeDefault = -1),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(67, 1), cofId, "Prior Shape", assetType = 24, invType = 18, assetId = priorShapeId, flags = WearableType.SHAPE.code),
            )
            extraFolderItems[alphaId] = listOf(
                MockGrid.MockInventoryItemSpec(shape1Id, alphaId, "Shape One", assetType = 13, invType = 18, assetId = shape1AssetId, flags = WearableType.SHAPE.code),
            )
            extraFolderItems[betaId] = listOf(
                MockGrid.MockInventoryItemSpec(shape2Id, betaId, "Shape Two", assetType = 13, invType = 18, assetId = shape2AssetId, flags = WearableType.SHAPE.code),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-single-layer-conflict-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                grid.sendAgentWearablesUpdate(
                    listOf(WornWearable(WearableType.SHAPE, priorShapeId, priorShapeAssetId, "Prior Shape")),
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "initial shape synced") {
                    session.wornWearables.value[WearableType.SHAPE]?.singleOrNull()
                }
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(relayId, "Relay", "@attachall:Outfits=force,getinvworn:Outfits=122")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 122") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 122 }?.second
                }

                // Only the final resolved shape (shape2Id) is worn in state and AgentIsNowWearing.
                assertEquals(
                    listOf(shape2Id),
                    session.wornWearables.value[WearableType.SHAPE].orEmpty().map { it.itemId },
                )
                val lastWorn = wornPackets.last()
                assertEquals(
                    listOf(shape2Id),
                    lastWorn.filter { (_, code) -> code == WearableType.SHAPE.code }.map { it.first },
                )

                // COF must link ONLY shape2Id — neither priorShapeId nor overwritten shape1Id.
                val cofTargets = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertEquals(setOf(shape2Id), cofTargets)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shared attach on known shared attachment point replaces once and appends subsequent items`(): Unit = runBlocking {
        val cofId = UUID(0, 150)
        val rlvRootId = UUID(0, 151)
        val outfitsId = UUID(0, 152)
        val cuffsId = UUID(0, 153)

        val priorCuffId = UUID(70, 1)
        val cuff1Id = UUID(70, 2)
        val cuff2Id = UUID(70, 3)
        val rightForearmPt = 21

        val singleRezzed = java.util.concurrent.CopyOnWriteArrayList<Pair<UUID, Int>>()
        val grid = MockGrid().apply {
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.RezSingleAttachmentFromInv) {
                    singleRezzed += decodeRezSingleAttachmentFromInv(pkt.body)
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(cuffsId, outfitsId, "Cuffs", typeDefault = -1),
            )
            extraFolderItems[cuffsId] = listOf(
                MockGrid.MockInventoryItemSpec(cuff1Id, cuffsId, "Cuff Inner", assetType = 6, invType = 6, assetId = UUID(71, 2)),
                MockGrid.MockInventoryItemSpec(cuff2Id, cuffsId, "Cuff Outer", assetType = 6, invType = 6, assetId = UUID(71, 3)),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(72, 1), cofId, "Old Forearm Cuff", assetType = 24, invType = 6, assetId = priorCuffId),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-shared-pt-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)

                // Seed known point 21 for priorCuff, cuff1, and cuff2 via local attach tracking.
                val priorCuffItem = InventoryItem(priorCuffId, MockGrid.INV_ROOT, "Old Forearm Cuff", assetType = 6, invType = 6, description = "", assetId = UUID(71, 1))
                val cuff1Item = InventoryItem(cuff1Id, cuffsId, "Cuff Inner", assetType = 6, invType = 6, description = "", assetId = UUID(71, 2))
                val cuff2Item = InventoryItem(cuff2Id, cuffsId, "Cuff Outer", assetType = 6, invType = 6, description = "", assetId = UUID(71, 3))
                assertTrue(session.attachInventoryItem(priorCuffItem, attachmentPt = rightForearmPt, add = true))
                assertTrue(session.attachInventoryItem(cuff1Item, attachmentPt = rightForearmPt, add = true))
                assertTrue(session.attachInventoryItem(cuff2Item, attachmentPt = rightForearmPt, add = true))
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "seed attach packets received") {
                    singleRezzed.takeIf { it.size >= 3 }
                }

                singleRezzed.clear()
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/Cuffs=force,getinvworn:Outfits=123")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 123") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 123 }?.second
                }

                // First attachment replaces on rightForearmPt; second appends with rightForearmPt | 0x80.
                assertEquals(
                    listOf(
                        cuff1Id to rightForearmPt,
                        cuff2Id to (rightForearmPt or Messages.ATTACHMENT_ADD_FLAG),
                    ),
                    singleRezzed.toList(),
                )
                val worn = session.wornItemIdsSnapshot()
                assertTrue("First cuff must stay worn", cuff1Id in worn)
                assertTrue("Second cuff must stay worn", cuff2Id in worn)
                assertFalse("Displaced prior cuff must be removed from worn set", priorCuffId in worn)

                val cofTargets = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertTrue("First cuff must be linked in COF", cuff1Id in cofTargets)
                assertTrue("Second cuff must be linked in COF", cuff2Id in cofTargets)
                assertFalse("Displaced prior cuff must be removed from COF", priorCuffId in cofTargets)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shared attach with multiple unknown-point attachments honors replaceExisting via RezMultipleAttachmentsFromInv`(): Unit = runBlocking {
        val cofId = UUID(0, 160)
        val rlvRootId = UUID(0, 161)
        val outfitsId = UUID(0, 162)
        val propsId = UUID(0, 163)

        val prop1Id = UUID(75, 1)
        val prop2Id = UUID(75, 2)

        val multiRezzed = java.util.concurrent.CopyOnWriteArrayList<Pair<Boolean, List<Pair<UUID, Int>>>>()
        val singleRezzed = java.util.concurrent.CopyOnWriteArrayList<Pair<UUID, Int>>()
        val grid = MockGrid().apply {
            onUdpPacket = { pkt ->
                when (pkt.messageId) {
                    Msg.RezMultipleAttachmentsFromInv -> multiRezzed += decodeRezMultipleAttachmentsFromInv(pkt.body)
                    Msg.RezSingleAttachmentFromInv -> singleRezzed += decodeRezSingleAttachmentFromInv(pkt.body)
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(propsId, outfitsId, "Props", typeDefault = -1),
            )
            extraFolderItems[propsId] = listOf(
                MockGrid.MockInventoryItemSpec(prop1Id, propsId, "Prop One", assetType = 6, invType = 6, assetId = UUID(76, 1)),
                MockGrid.MockInventoryItemSpec(prop2Id, propsId, "Prop Two", assetType = 6, invType = 6, assetId = UUID(76, 2)),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-multi-unknown-pt-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/Props=force,getinvworn:Outfits=124")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 124") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 124 }?.second
                }

                assertTrue("Multiple unknown-point attachments must not use RezSingleAttachmentFromInv", singleRezzed.isEmpty())
                assertEquals(1, multiRezzed.size)
                val (firstDetachAll, items) = multiRezzed.single()
                assertFalse("firstDetachAll must be false", firstDetachAll)
                assertEquals(
                    listOf(
                        prop1Id to Messages.ATTACHMENT_ADD_FLAG,
                        prop2Id to Messages.ATTACHMENT_ADD_FLAG,
                    ),
                    items,
                )
                val cofTargets = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertEquals(setOf(prop1Id, prop2Id), cofTargets)

                multiRezzed.clear()
                grid.sendOwnerSay(relayId, "Relay", "@attachover:Outfits/Props=force,getinvworn:Outfits=125")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 125") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 125 }?.second
                }
                assertEquals(1, multiRezzed.size)
                val (addFirstDetachAll, addItems) = multiRezzed.single()
                assertFalse("firstDetachAll must be false for attachover", addFirstDetachAll)
                assertEquals(
                    listOf(
                        prop1Id to Messages.ATTACHMENT_ADD_FLAG,
                        prop2Id to Messages.ATTACHMENT_ADD_FLAG,
                    ),
                    addItems,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shared attach multi-item unknown-point batch keeps both items on shared default point and detaches pre-existing unlocked items on confirm`(): Unit = runBlocking {
        val cofId = UUID(0, 165)
        val rlvRootId = UUID(0, 166)
        val outfitsId = UUID(0, 167)
        val propsId = UUID(0, 168)

        val oldPropId = UUID(77, 1)
        val tempPropId = UUID(77, 2)
        val prop1Id = UUID(77, 3)
        val prop2Id = UUID(77, 4)
        val sharedDefaultPoint = 6 // Right Hand

        val multiRezzed = java.util.concurrent.CopyOnWriteArrayList<Pair<Boolean, List<Pair<UUID, Int>>>>()
        val detachedLocalIds = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val grid = MockGrid().apply {
            onUdpPacket = { pkt ->
                when (pkt.messageId) {
                    Msg.RezMultipleAttachmentsFromInv -> multiRezzed += decodeRezMultipleAttachmentsFromInv(pkt.body)

                    Msg.ObjectDetach -> {
                        val reader = app.linkpoint.core.net.WireReader(pkt.body)
                        val _ = reader.uuid() // AgentID
                        val _ = reader.uuid() // SessionID
                        val count = reader.u8()
                        repeat(count) {
                            detachedLocalIds += reader.u32()
                        }
                    }
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(propsId, outfitsId, "Props", typeDefault = -1),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(78, 1), cofId, "Old Prop", assetType = 24, invType = 6, assetId = oldPropId),
            )
            extraFolderItems[propsId] = listOf(
                MockGrid.MockInventoryItemSpec(prop1Id, propsId, "Prop One", assetType = 6, invType = 6, assetId = UUID(78, 3)),
                MockGrid.MockInventoryItemSpec(prop2Id, propsId, "Prop Two", assetType = 6, invType = 6, assetId = UUID(78, 4)),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-multi-unknown-confirm-detach-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                session.setRlvaEnabled(true)

                val selfId = session.selfId!!
                val selfLocalId = kotlinx.coroutines.withTimeout(5_000L) {
                    session.scene.revision
                        .map { session.scene.findByFullId(selfId)?.localId }
                        .first { it != null }!!
                }
                // Pre-existing non-temporary attachment and temporary attachment on the same point.
                val oldPropLocalId = 501L
                val tempPropLocalId = 502L
                session.scene.putForTest(
                    app.linkpoint.core.scene.SimObject(
                        localId = oldPropLocalId,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = sharedDefaultPoint,
                        attachItemId = oldPropId,
                    ),
                )
                session.scene.putForTest(
                    app.linkpoint.core.scene.SimObject(
                        localId = tempPropLocalId,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = sharedDefaultPoint,
                        attachItemId = tempPropId,
                        updateFlags = app.linkpoint.core.scene.SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )
                session.reconcileAttachmentLifecycle()

                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/Props=force,getinvworn:Outfits=126")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 126") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 126 }?.second
                }

                assertEquals(1, multiRezzed.size)
                val (firstDetachAll, items) = multiRezzed.single()
                assertFalse("firstDetachAll must be false", firstDetachAll)
                assertEquals(
                    listOf(
                        prop1Id to Messages.ATTACHMENT_ADD_FLAG,
                        prop2Id to Messages.ATTACHMENT_ADD_FLAG,
                    ),
                    items,
                )
                assertTrue("Pre-existing attachment must not detach before simulator confirms discovered point", detachedLocalIds.isEmpty())

                // Simulator confirms prop1 on sharedDefaultPoint via real ObjectUpdate -> oldProp detaches; tempProp is untouched.
                session.scene.process(
                    app.linkpoint.core.net.Received(
                        Msg.ObjectUpdate,
                        encodeTestAttachmentObjectUpdate(
                            localId = 503L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = sharedDefaultPoint,
                            attachItemId = prop1Id,
                        ),
                    ),
                )
                session.reconcileAttachmentLifecycle()

                val _ = grid.awaitState(timeoutMs = 5_000L, what = "ObjectDetach for oldProp") {
                    detachedLocalIds.takeIf { oldPropLocalId in it }
                }
                assertEquals(listOf(oldPropLocalId), detachedLocalIds.toList())

                // Simulator confirms prop2 on the same sharedDefaultPoint -> point already cleared, prop1 stays attached.
                session.scene.process(
                    app.linkpoint.core.net.Received(
                        Msg.ObjectUpdate,
                        encodeTestAttachmentObjectUpdate(
                            localId = 504L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = sharedDefaultPoint,
                            attachItemId = prop2Id,
                        ),
                    ),
                )
                session.reconcileAttachmentLifecycle()
                assertEquals("Second batch item on same point must not trigger additional detach", listOf(oldPropLocalId), detachedLocalIds.toList())

                val cofTargets = kotlinx.coroutines.withTimeout(5_000L) {
                    session.inventory
                        .map { inv -> inv.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet() }
                        .first { oldPropId !in it && prop1Id in it && prop2Id in it }
                }
                assertEquals(setOf(prop1Id, prop2Id), cofTargets)

                val worn = session.wornItemIdsSnapshot()
                assertTrue("First batch item must remain worn", prop1Id in worn)
                assertTrue("Second batch item must remain worn", prop2Id in worn)
                assertFalse("Pre-existing unlocked item must be removed from worn set", oldPropId in worn)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shared attach multi-item unknown-point batch preserves RLVa-locked pre-existing attachment on discovered point`(): Unit = runBlocking {
        val cofId = UUID(0, 175)
        val rlvRootId = UUID(0, 176)
        val outfitsId = UUID(0, 177)
        val propsId = UUID(0, 178)

        val lockedPropId = UUID(79, 1)
        val lockedFullId = UUID(79, 10)
        val prop1Id = UUID(79, 2)
        val prop2Id = UUID(79, 3)
        val sharedDefaultPoint = 6 // Right Hand

        val multiRezzed = java.util.concurrent.CopyOnWriteArrayList<Pair<Boolean, List<Pair<UUID, Int>>>>()
        val detachedLocalIds = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val detachedInvIds = java.util.concurrent.CopyOnWriteArrayList<UUID>()
        val grid = MockGrid().apply {
            onUdpPacket = { pkt ->
                when (pkt.messageId) {
                    Msg.RezMultipleAttachmentsFromInv -> multiRezzed += decodeRezMultipleAttachmentsFromInv(pkt.body)

                    Msg.ObjectDetach -> {
                        val reader = app.linkpoint.core.net.WireReader(pkt.body)
                        val _ = reader.uuid()
                        val _ = reader.uuid()
                        val count = reader.u8()
                        repeat(count) { detachedLocalIds += reader.u32() }
                    }

                    Msg.DetachAttachmentIntoInv -> {
                        val reader = app.linkpoint.core.net.WireReader(pkt.body)
                        val _ = reader.uuid()
                        detachedInvIds += reader.uuid()
                    }
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(propsId, outfitsId, "Props", typeDefault = -1),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(80, 10), cofId, "Locked Cuff", assetType = 24, invType = 6, assetId = lockedPropId),
            )
            extraFolderItems[propsId] = listOf(
                MockGrid.MockInventoryItemSpec(prop1Id, propsId, "Prop One", assetType = 6, invType = 6, assetId = UUID(80, 11)),
                MockGrid.MockInventoryItemSpec(prop2Id, propsId, "Prop Two", assetType = 6, invType = 6, assetId = UUID(80, 12)),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-multi-unknown-locked-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                session.setRlvaEnabled(true)

                val selfId = session.selfId!!
                val selfLocalId = kotlinx.coroutines.withTimeout(5_000L) {
                    session.scene.revision
                        .map { session.scene.findByFullId(selfId)?.localId }
                        .first { it != null }!!
                }
                session.scene.putForTest(
                    app.linkpoint.core.scene.SimObject(
                        localId = 601L,
                        fullId = lockedFullId,
                        parentId = selfLocalId,
                        attachmentPoint = sharedDefaultPoint,
                        attachItemId = lockedPropId,
                    ),
                )
                session.reconcileAttachmentLifecycle()
                val _ = session.rlva.processCommand(lockedFullId, "Locked Cuff", "@detach=n")

                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/Props=force,getinvworn:Outfits=127")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 127") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 127 }?.second
                }

                assertEquals(1, multiRezzed.size)
                val (firstDetachAll, items) = multiRezzed.single()
                assertFalse("firstDetachAll must be false", firstDetachAll)
                assertEquals(
                    listOf(
                        prop1Id to Messages.ATTACHMENT_ADD_FLAG,
                        prop2Id to Messages.ATTACHMENT_ADD_FLAG,
                    ),
                    items,
                )

                // Simulator confirms both batch items on the locked item's point via real ObjectUpdate packets.
                session.scene.process(
                    app.linkpoint.core.net.Received(
                        Msg.ObjectUpdate,
                        encodeTestAttachmentObjectUpdate(
                            localId = 602L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = sharedDefaultPoint,
                            attachItemId = prop1Id,
                        ),
                    ),
                )
                session.scene.process(
                    app.linkpoint.core.net.Received(
                        Msg.ObjectUpdate,
                        encodeTestAttachmentObjectUpdate(
                            localId = 603L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = sharedDefaultPoint,
                            attachItemId = prop2Id,
                        ),
                    ),
                )
                session.reconcileAttachmentLifecycle()

                assertTrue("Locked pre-existing attachment must not be detached via ObjectDetach", detachedLocalIds.isEmpty())
                assertTrue("Locked pre-existing attachment must not be detached via DetachAttachmentIntoInv", detachedInvIds.isEmpty())

                val worn = session.wornItemIdsSnapshot()
                assertTrue("Locked pre-existing attachment must remain worn", lockedPropId in worn)
                assertTrue("First batch item must remain worn", prop1Id in worn)
                assertTrue("Second batch item must remain worn", prop2Id in worn)

                val cofTargets = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertEquals(setOf(lockedPropId, prop1Id, prop2Id), cofTargets)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `simulator detach during active pendingOptimisticCofAdds removes stale COF link`(): Unit = runBlocking {
        val cofId = UUID(0, 185)
        val rlvRootId = UUID(0, 186)
        val outfitsId = UUID(0, 187)
        val propsId = UUID(0, 188)

        val prop1Id = UUID(85, 1)
        val prop2Id = UUID(85, 2)

        val grid = MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(propsId, outfitsId, "Props", typeDefault = -1),
            )
            extraFolderItems[propsId] = listOf(
                MockGrid.MockInventoryItemSpec(prop1Id, propsId, "Prop One", assetType = 6, invType = 6, assetId = UUID(86, 1)),
                MockGrid.MockInventoryItemSpec(prop2Id, propsId, "Prop Two", assetType = 6, invType = 6, assetId = UUID(86, 2)),
            )
        }

        val enteredSync = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseSync = kotlinx.coroutines.CompletableDeferred<Unit>()
        val deletedLinkIds = java.util.concurrent.CopyOnWriteArrayList<String>()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun purgeFolder(folderId: String): Boolean = true
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun renameItem(itemId: String, newName: String): String = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean {
                val _ = deletedLinkIds.add(itemId)
                return true
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun createLink(
                folderId: String,
                targetId: String,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String = UUID.randomUUID().toString()

            override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> {
                val _ = enteredSync.complete(Unit)
                releaseSync.await()
                return links.map { UUID.randomUUID().toString() }
            }
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-early-detach-cof-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.regionTransitionAttachmentGraceMs = 50L
                session.connect(login)
                session.setRlvaEnabled(true)
                val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(
                    timeoutMs = 5_000L,
                    what = "region transition settled",
                ) { active -> !active }

                val repo = InventoryRepository(aisClient = ais, udpDataSource = UdpInventoryDataSource())
                ViewerSession::class.java.getDeclaredField("inventoryRepoOverrideForTest").apply { isAccessible = true }.set(session, repo)

                val selfId = session.selfId!!
                val selfLocalId = kotlinx.coroutines.withTimeout(5_000L) {
                    session.scene.revision
                        .map { session.scene.findByFullId(selfId)?.localId }
                        .first { it != null }!!
                }

                session.rlvaCofSyncTimeoutMs = 5_000L
                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(relayId, "Relay", "@attach:Outfits/Props=force,getinvworn:Outfits=128")
                kotlinx.coroutines.withTimeout(5_000L) { enteredSync.await() }

                assertTrue("prop1Id must be in pendingOptimisticCofAdds while COF sync is in flight", session.attachmentStateReconciler.isPendingOptimisticCofAdd(prop1Id))

                // Simulator attaches prop1 then immediately detaches it before createLinks writes the COF link.
                val prop1LocalId = 701L
                session.scene.process(
                    app.linkpoint.core.net.Received(
                        Msg.ObjectUpdate,
                        encodeTestAttachmentObjectUpdate(
                            localId = prop1LocalId,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = 6,
                            attachItemId = prop1Id,
                        ),
                    ),
                )
                session.scene.process(
                    app.linkpoint.core.net.Received(
                        Msg.KillObject,
                        app.linkpoint.core.net.WireWriter().u8(1).u32(prop1LocalId).toByteArray(),
                    ),
                )
                session.reconcileAttachmentLifecycle()

                // Release the in-flight COF add; the enqueued COF removal must clean up prop1Id.
                val _ = releaseSync.complete(Unit)
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 128") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 128 }?.second
                }
                val cofTargets = kotlinx.coroutines.withTimeout(5_000L) {
                    session.inventory
                        .map { inv -> inv.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet() }
                        .first { prop1Id !in it && prop2Id in it }
                }
                assertEquals(setOf(prop2Id), cofTargets)
                assertTrue("Early simulator detach must delete the stale COF link", deletedLinkIds.isNotEmpty())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    private fun encodeTestAttachmentObjectUpdate(
        localId: Long,
        fullId: UUID,
        parentId: Long,
        attachmentPoint: Int,
        attachItemId: UUID,
    ): ByteArray {
        val p = attachmentPoint and 0x7F
        val stateByte = ((p and 0x0F) shl 4) or ((p and 0xF0) shr 4)
        return app.linkpoint.core.net.WireWriter()
            .u64(0L).u16(0)
            .u8(1)
            .u32(localId).u8(stateByte)
            .uuid(fullId).u32(0L)
            .u8(app.linkpoint.core.scene.PCode.PRIM).u8(3).u8(0)
            .vec3(0.5f, 0.5f, 0.5f)
            .bin1(ByteArray(0))
            .u32(parentId)
            .u32(0L)
            .u8(0x10).u8(1)
            .u16(0).u16(0)
            .u8(100).u8(100)
            .u8(0).u8(0)
            .u8(0).u8(0).u8(0)
            .u8(0).u8(0)
            .u8(0).u8(0)
            .u16(0).u16(0).u16(0)
            .bin2(ByteArray(0)).bin1(ByteArray(0))
            .str2("AttachItemID STRING RW DS $attachItemId").bin2(ByteArray(0))
            .str1("").bytes(ByteArray(4)).str1("")
            .bin1(ByteArray(0))
            .bin1(ByteArray(0))
            .uuid(Messages.NULL_UUID).uuid(Messages.NULL_UUID).f32(0f).u8(0).f32(0f)
            .u8(0).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
            .toByteArray()
    }

    @Test
    fun `shared attach respects locked wearable slot and does not clear prior layers`(): Unit = runBlocking {
        val cofId = UUID(0, 170)
        val rlvRootId = UUID(0, 171)
        val outfitsId = UUID(0, 172)
        val tattoosId = UUID(0, 173)

        val lockedTattooId = UUID(80, 1)
        val lockedTattooAssetId = UUID(81, 1)
        val newTattoo1Id = UUID(80, 2)
        val newTattoo1AssetId = UUID(81, 2)
        val newTattoo2Id = UUID(80, 3)
        val newTattoo2AssetId = UUID(81, 3)

        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(tattoosId, outfitsId, "Tattoos", typeDefault = -1),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(82, 1), cofId, "Locked Tattoo", assetType = 24, invType = 18, assetId = lockedTattooId, flags = WearableType.TATTOO.code),
            )
            extraFolderItems[tattoosId] = listOf(
                MockGrid.MockInventoryItemSpec(newTattoo1Id, tattoosId, "New Tattoo 1", assetType = 5, invType = 18, assetId = newTattoo1AssetId, flags = WearableType.TATTOO.code),
                MockGrid.MockInventoryItemSpec(newTattoo2Id, tattoosId, "New Tattoo 2", assetType = 5, invType = 18, assetId = newTattoo2AssetId, flags = WearableType.TATTOO.code),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-locked-slot-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                grid.sendAgentWearablesUpdate(
                    listOf(WornWearable(WearableType.TATTOO, lockedTattooId, lockedTattooAssetId, "Locked Tattoo")),
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "locked tattoo synced") {
                    session.wornWearables.value[WearableType.TATTOO]?.singleOrNull()
                }
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(relayId, "Relay", "@remoutfit:tattoo=n,attach:Outfits/Tattoos=force,getinvworn:Outfits=125")
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 125") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 125 }?.second
                }

                // Locked tattoo slot must remain untouched and neither new tattoo may replace it.
                assertEquals(
                    listOf(lockedTattooId),
                    session.wornWearables.value[WearableType.TATTOO].orEmpty().map { it.itemId },
                )
                val cofTargets = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertEquals(setOf(lockedTattooId), cofTargets)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `CofSyncCoordinator syncAddItems never creates a COF link for an item present in replacedItemIds`(): Unit = runBlocking {
        val rootId = UUID(0, 180)
        val cofId = UUID(0, 181)
        val supersededShape = InventoryItem(UUID(85, 1), rootId, "Superseded Shape", assetType = 13, invType = 18, description = "", assetId = UUID(86, 1), flags = WearableType.SHAPE.code)
        val finalShape = InventoryItem(UUID(85, 2), rootId, "Final Shape", assetType = 13, invType = 18, description = "", assetId = UUID(86, 2), flags = WearableType.SHAPE.code)

        val createdTargets = mutableListOf<String>()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = false
            override suspend fun purgeFolder(folderId: String): Boolean = false
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun renameItem(itemId: String, newName: String): String = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun createLink(
                folderId: String,
                targetId: String,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String {
                createdTargets += targetId
                return UUID.randomUUID().toString()
            }
            override suspend fun createLinks(
                folderId: String,
                links: List<AisLinkRequest>,
            ): List<String?> = links.map { req ->
                createLink(folderId, req.targetId, req.assetType, req.invType, req.name, req.description)
            }
        }
        val repo = InventoryRepository(ais, UdpInventoryDataSource())
        val invFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                ),
                items = mapOf(
                    cofId to emptyList(),
                    rootId to listOf(supersededShape, finalShape),
                ),
                loaded = setOf(cofId, rootId),
            ),
        )
        val coordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = { error("COF already loaded") },
            repositoryProvider = { repo },
            onSyncFailure = { msg, cause -> error("Unexpected sync failure: $msg ($cause)") },
        )

        val ok = coordinator.syncAddItems(
            itemsToLink = listOf(supersededShape, finalShape),
            replacedItemIds = setOf(supersededShape.id),
        ).succeeded
        assertTrue(ok)
        assertEquals(listOf(finalShape.id.toString()), createdTargets)
        val cofTargets = invFlow.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
        assertEquals(setOf(finalShape.id), cofTargets)
    }

    @Test
    fun `scripted #RLV attach attachover attachall and detach bypass global manual locks while keeping manual and per-target locks enforced`(): Unit = runBlocking {
        val cofId = UUID(0, 190)
        val rlvRootId = UUID(0, 191)
        val outfitsId = UUID(0, 192)
        val formalId = UUID(0, 193)
        val formalSubId = UUID(0, 194)
        val extraId = UUID(0, 195)
        val lockedFolderId = UUID(0, 196)

        val shirtId = UUID(90, 1)
        val shirtAssetId = UUID(91, 1)
        val pantsId = UUID(90, 2)
        val pantsAssetId = UUID(91, 2)
        val staleJacketId = UUID(90, 3)
        val staleJacketAssetId = UUID(91, 3)
        val badgeId = UUID(90, 4)
        val subCuffId = UUID(90, 5)
        val extraTattooId = UUID(90, 6)
        val extraTattooAssetId = UUID(91, 6)
        val lockedFolderItemId = UUID(90, 7)
        val shapeId = UUID(90, 8)
        val shapeAssetId = UUID(91, 8)

        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(formalId, outfitsId, "Formal", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(formalSubId, formalId, "Accessories", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(extraId, outfitsId, "Extra", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedFolderId, outfitsId, "Locked", typeDefault = -1),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(92, 1), cofId, "Base Shape", assetType = 24, invType = 18, assetId = shapeId, flags = WearableType.SHAPE.code),
                // Stale COF link for an unworn jacket that lives in #RLV/Outfits/Formal (tests stale COF cleanup on detach).
                MockGrid.MockInventoryItemSpec(UUID(92, 2), cofId, "Stale Formal Jacket", assetType = 24, invType = 18, assetId = staleJacketId, flags = WearableType.JACKET.code),
            )
            extraFolderItems[formalId] = listOf(
                MockGrid.MockInventoryItemSpec(shirtId, formalId, "Formal Shirt", assetType = 5, invType = 18, assetId = shirtAssetId, flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(pantsId, formalId, "Formal Pants", assetType = 5, invType = 18, assetId = pantsAssetId, flags = WearableType.PANTS.code),
                MockGrid.MockInventoryItemSpec(staleJacketId, formalId, "Stale Formal Jacket", assetType = 5, invType = 18, assetId = staleJacketAssetId, flags = WearableType.JACKET.code),
                MockGrid.MockInventoryItemSpec(badgeId, formalId, "Formal Badge", assetType = 6, invType = 6, assetId = UUID(91, 4)),
                MockGrid.MockInventoryItemSpec(shapeId, formalId, "Base Shape", assetType = 13, invType = 18, assetId = shapeAssetId, flags = WearableType.SHAPE.code),
            )
            extraFolderItems[formalSubId] = listOf(
                MockGrid.MockInventoryItemSpec(subCuffId, formalSubId, "Sub Cuff", assetType = 6, invType = 6, assetId = UUID(91, 5)),
            )
            extraFolderItems[extraId] = listOf(
                MockGrid.MockInventoryItemSpec(extraTattooId, extraId, "Extra Tattoo", assetType = 5, invType = 18, assetId = extraTattooAssetId, flags = WearableType.TATTOO.code),
            )
            extraFolderItems[lockedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(lockedFolderItemId, lockedFolderId, "Locked Charm", assetType = 6, invType = 6, assetId = UUID(91, 7)),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-global-manual-lock-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                grid.sendAgentWearablesUpdate(
                    listOf(WornWearable(WearableType.SHAPE, shapeId, shapeAssetId, "Base Shape")),
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "initial shape synced") {
                    session.wornWearables.value[WearableType.SHAPE]?.singleOrNull()
                }
                session.setRlvaEnabled(true)

                suspend fun awaitReply(channel: Int): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel $channel") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == channel }?.second
                }

                val collarId = UUID.randomUUID()
                // Lock all global manual outfit and attachment controls.
                grid.sendOwnerSay(
                    collarId,
                    "Collar",
                    "@addattach=n,defaultwear=n,remattach=n,addoutfit=n,remoutfit=n,version=201",
                )
                val _ = awaitReply(201)

                // Manual wear and attach must remain blocked by the global locks.
                val manualShirt = InventoryItem(shirtId, formalId, "Formal Shirt", assetType = 5, invType = 18, description = "", assetId = shirtAssetId, flags = WearableType.SHIRT.code)
                val manualBadge = InventoryItem(badgeId, formalId, "Formal Badge", assetType = 6, invType = 6, description = "", assetId = UUID(91, 4))
                assertFalse("Manual wear must be blocked by global @addoutfit=n", session.wearItem(manualShirt))
                assertFalse("Manual attach must be blocked by global @addattach=n / @defaultwear=n", session.attachInventoryItem(manualBadge, attachmentPt = 0, add = true))

                // 1. Scripted @attach:Outfits/Formal=force wears unlocked wearables and attachment under global manual locks.
                grid.sendOwnerSay(collarId, "Collar", "@attach:Outfits/Formal=force,getinvworn:Outfits=202")
                val _ = awaitReply(202)
                assertTrue(shirtId in session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId })
                assertTrue(pantsId in session.wornWearables.value[WearableType.PANTS].orEmpty().map { it.itemId })
                assertTrue(badgeId in session.wornItemIdsSnapshot())
                assertFalse("Non-recursive @attach must not wear descendant folder item", subCuffId in session.wornItemIdsSnapshot())

                // Manual remove and detach must remain blocked by global @remoutfit=n / @remattach=n.
                assertFalse("Manual takeOffWearableResult must be blocked by global @remoutfit=n", session.takeOffWearableResult(WearableType.SHIRT).isSuccess)
                assertFalse("Manual detachInventoryItem must be blocked by global @remattach=n", session.detachInventoryItem(badgeId))

                // 2. Scripted @attachover:Outfits/Extra=force adds unlocked wearable under global manual locks.
                grid.sendOwnerSay(collarId, "Collar", "@attachover:Outfits/Extra=force,getinvworn:Outfits=203")
                val _ = awaitReply(203)
                assertTrue(extraTattooId in session.wornWearables.value[WearableType.TATTOO].orEmpty().map { it.itemId })

                // 3. Scripted @attachall:Outfits/Formal=force recursively wears descendant Sub Cuff under global manual locks.
                grid.sendOwnerSay(collarId, "Collar", "@attachall:Outfits/Formal=force,getinvworn:Outfits=204")
                val _ = awaitReply(204)
                assertTrue(subCuffId in session.wornItemIdsSnapshot())

                // 4. Per-layer @remoutfit:pants=n blocks pants detach while @detach:Outfits/Formal=force removes unlocked shirt, badge, and stale jacket COF link, keeping body part shape intact.
                grid.sendOwnerSay(collarId, "Collar", "@remoutfit:pants=n,detach:Outfits/Formal=force,getinvworn:Outfits=205")
                val _ = awaitReply(205)
                assertTrue("Unlocked shirt must be detached by scripted #RLV detach under global @remoutfit=n", session.wornWearables.value[WearableType.SHIRT].orEmpty().isEmpty())
                assertTrue("Per-layer @remoutfit:pants=n must still block scripted detach of pants", pantsId in session.wornWearables.value[WearableType.PANTS].orEmpty().map { it.itemId })
                assertTrue("Body part shape must remain protected on scripted detach", shapeId in session.wornWearables.value[WearableType.SHAPE].orEmpty().map { it.itemId })
                assertFalse("Unlocked badge must be detached by scripted #RLV detach under global @remattach=n", badgeId in session.wornItemIdsSnapshot())
                val cofTargetsAfterDetach = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Stale jacket COF link must be cleaned up under global @remoutfit=n", staleJacketId in cofTargetsAfterDetach)
                assertFalse("Detached shirt COF link must be removed", shirtId in cofTargetsAfterDetach)

                // 5. Per-layer @addoutfit:shirt=n and folder @attach:Outfits/Locked=n still block scripted #RLV attach.
                grid.sendOwnerSay(collarId, "Collar", "@addoutfit:shirt=n,attach:Outfits/Locked=n,attach:Outfits/Formal=force,attach:Outfits/Locked=force,getinvworn:Outfits=206")
                val _ = awaitReply(206)
                assertTrue("Per-layer @addoutfit:shirt=n must block scripted attach of shirt", session.wornWearables.value[WearableType.SHIRT].orEmpty().isEmpty())
                assertFalse("Folder @attach:Outfits/Locked=n must block scripted attach of Locked Charm", lockedFolderItemId in session.wornItemIdsSnapshot())
                assertTrue("Unlocked badge in same folder must still attach", badgeId in session.wornItemIdsSnapshot())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `RLVa shared attaches guard known-point, single unknown-point, and batch unknown-point items in pendingOptimisticCofAdds and clear on completion, error, and timeout`(): Unit = runBlocking {
        val cofId = UUID(0, 210)
        val rlvRootId = UUID(0, 211)
        val outfitsId = UUID(0, 212)
        val mixedFolderId = UUID(0, 213)
        val singleFolderId = UUID(0, 214)
        val errorFolderId = UUID(0, 215)
        val timeoutFolderId = UUID(0, 216)

        val knownPtId = UUID(95, 1)
        val batchUnknown1Id = UUID(95, 2)
        val batchUnknown2Id = UUID(95, 3)
        val singleUnknownId = UUID(95, 4)
        val errorItemId = UUID(95, 5)
        val timeoutItemId = UUID(95, 6)

        val grid = MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(mixedFolderId, outfitsId, "Mixed", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(singleFolderId, outfitsId, "Single", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(errorFolderId, outfitsId, "Err", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(timeoutFolderId, outfitsId, "Timeout", typeDefault = -1),
            )
            extraFolderItems[mixedFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(knownPtId, mixedFolderId, "Known Pt Cuff", assetType = 6, invType = 6, assetId = UUID(96, 1)),
                MockGrid.MockInventoryItemSpec(batchUnknown1Id, mixedFolderId, "Unknown Prop A", assetType = 6, invType = 6, assetId = UUID(96, 2)),
                MockGrid.MockInventoryItemSpec(batchUnknown2Id, mixedFolderId, "Unknown Prop B", assetType = 6, invType = 6, assetId = UUID(96, 3)),
            )
            extraFolderItems[singleFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(singleUnknownId, singleFolderId, "Single Unknown", assetType = 6, invType = 6, assetId = UUID(96, 4)),
            )
            extraFolderItems[errorFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(errorItemId, errorFolderId, "Error Item", assetType = 6, invType = 6, assetId = UUID(96, 5)),
            )
            extraFolderItems[timeoutFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(timeoutItemId, timeoutFolderId, "Timeout Item", assetType = 6, invType = 6, assetId = UUID(96, 6)),
            )
        }

        val createLinksBatches = java.util.Collections.synchronizedList(mutableListOf<List<String>>())
        var enteredSync = kotlinx.coroutines.CompletableDeferred<Unit>()
        var releaseSync = kotlinx.coroutines.CompletableDeferred<Unit>()
        var failSync = false
        var hangSync = false

        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun purgeFolder(folderId: String): Boolean = true
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun renameItem(itemId: String, newName: String): String = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun createLink(
                folderId: String,
                targetId: String,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String = UUID.randomUUID().toString()

            override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> {
                val _ = createLinksBatches.add(links.map { it.targetId })
                val _ = enteredSync.complete(Unit)
                if (hangSync) {
                    delay(10_000L)
                } else {
                    releaseSync.await()
                }
                if (failSync) {
                    throw java.io.IOException("Simulated RLVa COF sync error")
                }
                return links.map { UUID.randomUUID().toString() }
            }
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-optimistic-cof-add-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                session.setRlvaEnabled(true)

                // Override inventory repository so we can deterministically pause COF sync mid-flight.
                val repo = InventoryRepository(aisClient = ais, udpDataSource = UdpInventoryDataSource())
                ViewerSession::class.java.getDeclaredField("inventoryRepoOverrideForTest").apply { isAccessible = true }.set(session, repo)

                // Ensure self avatar exists in SceneStore so reconcileAttachmentLifecycle processes Attached events.
                val selfId = session.selfId!!
                val selfLocalId = session.scene.findByFullId(selfId)?.localId ?: 900L.also {
                    session.scene.putForTest(app.linkpoint.core.scene.SimObject(localId = it, fullId = selfId, pcode = app.linkpoint.core.scene.PCode.AVATAR))
                }
                // Pre-register a known attachment point for knownPtId so it takes the known-point recordAttach branch.
                session.attachmentStateReconciler.recordAttach(listOf(knownPtId), attachmentPt = 5)

                val reconcileMethod = ViewerSession::class.java.getDeclaredMethod("reconcileAttachmentLifecycle").apply { isAccessible = true }
                val relayId = UUID.randomUUID()

                suspend fun awaitReply(channel: Int): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel $channel") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == channel }?.second
                }

                // 1. Mixed folder: 1 known-point (recordAttach) + 2 unknown-point (recordBatchPendingAttach).
                session.rlvaCofSyncTimeoutMs = 5_000L
                grid.sendOwnerSay(relayId, "Relay", "@attachover:Outfits/Mixed=force,getinvworn:Outfits=301")
                kotlinx.coroutines.withTimeout(5_000L) { enteredSync.await() }

                assertTrue("knownPtId must be guarded during RLVa COF sync", session.attachmentStateReconciler.isPendingOptimisticCofAdd(knownPtId))
                assertTrue("batchUnknown1Id must be guarded during RLVa COF sync", session.attachmentStateReconciler.isPendingOptimisticCofAdd(batchUnknown1Id))
                assertTrue("batchUnknown2Id must be guarded during RLVa COF sync", session.attachmentStateReconciler.isPendingOptimisticCofAdd(batchUnknown2Id))

                // Simulate simulator Attached events arriving before batch COF sync completes.
                session.scene.putForTest(app.linkpoint.core.scene.SimObject(localId = 901L, fullId = UUID.randomUUID(), parentId = selfLocalId, attachmentPoint = 5, attachItemId = knownPtId))
                session.scene.putForTest(app.linkpoint.core.scene.SimObject(localId = 902L, fullId = UUID.randomUUID(), parentId = selfLocalId, attachmentPoint = 6, attachItemId = batchUnknown1Id))
                session.scene.putForTest(app.linkpoint.core.scene.SimObject(localId = 903L, fullId = UUID.randomUUID(), parentId = selfLocalId, attachmentPoint = 7, attachItemId = batchUnknown2Id))
                val _ = reconcileMethod.invoke(session)

                val _ = releaseSync.complete(Unit)
                val _ = awaitReply(301)

                assertEquals("No duplicate per-attachment syncAddItems should be enqueued for mixed RLVa attach", 1, createLinksBatches.size)
                assertFalse("knownPtId guard must clear on completion", session.attachmentStateReconciler.isPendingOptimisticCofAdd(knownPtId))
                assertFalse("batchUnknown1Id guard must clear on completion", session.attachmentStateReconciler.isPendingOptimisticCofAdd(batchUnknown1Id))
                assertFalse("batchUnknown2Id guard must clear on completion", session.attachmentStateReconciler.isPendingOptimisticCofAdd(batchUnknown2Id))

                // 2. Single unknown-point attachment (recordAttach single branch).
                createLinksBatches.clear()
                enteredSync = kotlinx.coroutines.CompletableDeferred()
                releaseSync = kotlinx.coroutines.CompletableDeferred()
                grid.sendOwnerSay(relayId, "Relay", "@attachover:Outfits/Single=force,getinvworn:Outfits=302")
                kotlinx.coroutines.withTimeout(5_000L) { enteredSync.await() }

                assertTrue("singleUnknownId must be guarded during RLVa COF sync", session.attachmentStateReconciler.isPendingOptimisticCofAdd(singleUnknownId))
                session.scene.putForTest(app.linkpoint.core.scene.SimObject(localId = 904L, fullId = UUID.randomUUID(), parentId = selfLocalId, attachmentPoint = 8, attachItemId = singleUnknownId))
                val _ = reconcileMethod.invoke(session)

                val _ = releaseSync.complete(Unit)
                val _ = awaitReply(302)

                assertEquals("No duplicate syncAddItems should be enqueued for single unknown-point RLVa attach", 1, createLinksBatches.size)
                assertFalse("singleUnknownId guard must clear on completion", session.attachmentStateReconciler.isPendingOptimisticCofAdd(singleUnknownId))

                // 3. Error path: COF sync throws -> guard must still be cleared.
                enteredSync = kotlinx.coroutines.CompletableDeferred()
                releaseSync = kotlinx.coroutines.CompletableDeferred()
                failSync = true
                grid.sendOwnerSay(relayId, "Relay", "@attachover:Outfits/Err=force,getinvworn:Outfits=303")
                kotlinx.coroutines.withTimeout(5_000L) { enteredSync.await() }
                assertTrue("errorItemId must be guarded during RLVa COF sync", session.attachmentStateReconciler.isPendingOptimisticCofAdd(errorItemId))
                val _ = releaseSync.complete(Unit)
                val _ = awaitReply(303)
                assertFalse("errorItemId guard must clear after COF sync error", session.attachmentStateReconciler.isPendingOptimisticCofAdd(errorItemId))

                // 4. Timeout path: COF sync exceeds rlvaCofSyncTimeoutMs -> guard must still be cleared.
                enteredSync = kotlinx.coroutines.CompletableDeferred()
                failSync = false
                hangSync = true
                session.rlvaCofSyncTimeoutMs = 150L
                grid.sendOwnerSay(relayId, "Relay", "@attachover:Outfits/Timeout=force,getinvworn:Outfits=304")
                kotlinx.coroutines.withTimeout(5_000L) { enteredSync.await() }
                assertTrue("timeoutItemId must be guarded during RLVa COF sync", session.attachmentStateReconciler.isPendingOptimisticCofAdd(timeoutItemId))
                val _ = awaitReply(304)
                assertFalse("timeoutItemId guard must clear after rlvaCofSyncTimeoutMs timeout", session.attachmentStateReconciler.isPendingOptimisticCofAdd(timeoutItemId))

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shared detach before AgentWearablesUpdate waits for sync, fails closed on timeout for wearables while detaching attachments, and keeps getinvworn consistent`(): Unit = runBlocking {
        val cofId = UUID(0, 220)
        val rlvRootId = UUID(0, 221)
        val outfitsId = UUID(0, 222)
        val mixedId = UUID(0, 223)

        val shapeId = UUID(101, 1)
        val shapeAssetId = UUID(102, 1)
        val shirtId = UUID(101, 2)
        val shirtAssetId = UUID(102, 2)
        val cuffId = UUID(101, 3)

        val wornPackets = java.util.concurrent.CopyOnWriteArrayList<List<Pair<UUID, Int>>>()
        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.AgentIsNowWearing) {
                    wornPackets += decodeAgentIsNowWearing(pkt.body)
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(mixedId, outfitsId, "Mixed", typeDefault = -1),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(103, 1), cofId, "Base Shape", assetType = 24, invType = 18, assetId = shapeId, flags = WearableType.SHAPE.code),
                MockGrid.MockInventoryItemSpec(UUID(103, 2), cofId, "Formal Shirt", assetType = 24, invType = 18, assetId = shirtId, flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(UUID(103, 3), cofId, "Wrist Cuff", assetType = 24, invType = 6, assetId = cuffId),
            )
            extraFolderItems[mixedId] = listOf(
                MockGrid.MockInventoryItemSpec(shirtId, mixedId, "Formal Shirt", assetType = 5, invType = 18, assetId = shirtAssetId, flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(cuffId, mixedId, "Wrist Cuff", assetType = 6, invType = 6, assetId = UUID(102, 3)),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-detach-presync-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.rlvaWearablesSyncTimeoutMs = 150L
                session.connect(login)
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                suspend fun awaitReply(channel: Int): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel $channel") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == channel }?.second
                }

                // 1. Before AgentWearablesUpdate arrives, @detach times out waiting for wearables:
                //    unlocked attachment still detaches, wearable COF link stays intact, no AgentIsNowWearing is sent,
                //    and @getinvworn reports Mixed|20 (1 of 2 items still worn).
                val detachesBefore = grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv }
                grid.sendOwnerSay(relayId, "Relay", "@detach:Outfits/Mixed=force,getinvworn:Outfits=401")
                val replyAfterTimeout = awaitReply(401)
                assertEquals("|02,Mixed|20", replyAfterTimeout)
                assertTrue("Unlocked attachment must still detach on wearables sync timeout", grid.packetsReceived.count { it == Msg.DetachAttachmentIntoInv } > detachesBefore)
                assertTrue("AgentIsNowWearing must not be sent when wearables sync timed out", wornPackets.isEmpty())
                val cofTargetsAfterTimeout = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertTrue("Shirt COF link must remain intact when wearables sync times out", shirtId in cofTargetsAfterTimeout)
                assertTrue("Shape COF link must remain intact", shapeId in cofTargetsAfterTimeout)
                assertFalse("Detached cuff COF link must be removed even on wearables sync timeout", cuffId in cofTargetsAfterTimeout)

                // 2. When AgentWearablesUpdate arrives during the wait window, @detach waits for sync,
                //    removes unlocked shirt via AgentIsNowWearing, clears its COF link, and @getinvworn reports Mixed|10.
                session.rlvaWearablesSyncTimeoutMs = 3_000L
                grid.sendOwnerSay(relayId, "Relay", "@detach:Outfits/Mixed=force,getinvworn:Outfits=402")
                grid.sendAgentWearablesUpdate(
                    listOf(
                        WornWearable(WearableType.SHAPE, shapeId, shapeAssetId, "Base Shape"),
                        WornWearable(WearableType.SHIRT, shirtId, shirtAssetId, "Formal Shirt"),
                    ),
                )
                val replyAfterSync = awaitReply(402)
                assertEquals("|01,Mixed|10", replyAfterSync)
                assertTrue("AgentIsNowWearing must be sent after wearables sync commits removal", wornPackets.isNotEmpty())
                val lastWorn = wornPackets.last()
                assertTrue("Mandatory shape must remain in AgentIsNowWearing", shapeId to WearableType.SHAPE.code in lastWorn)
                assertFalse("Removed shirt must not appear in AgentIsNowWearing", lastWorn.any { (id, _) -> id == shirtId })
                assertNull("Shirt must be removed from wornWearables", session.wornWearables.value[WearableType.SHIRT])
                assertEquals(shapeId, session.wornWearables.value[WearableType.SHAPE]?.singleOrNull()?.itemId)
                val cofTargetsAfterSync = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Shirt COF link must be removed after wearable removal commits", shirtId in cofTargetsAfterSync)
                assertTrue("Shape COF link must remain intact", shapeId in cofTargetsAfterSync)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shared detach bounds stalled COF link removal with rlvaCofSyncTimeoutMs, releases outfit lock, replies to next query, and clears layer-order guards`(): Unit = runBlocking {
        val cofId = UUID(0, 224)
        val rlvRootId = UUID(0, 225)
        val outfitsId = UUID(0, 226)
        val timeoutFolderId = UUID(0, 227)

        val shapeId = UUID(104, 1)
        val shapeAssetId = UUID(105, 1)
        val baseShirtId = UUID(104, 2)
        val baseShirtAssetId = UUID(105, 2)
        val outerShirtId = UUID(104, 3)
        val outerShirtAssetId = UUID(105, 3)

        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(timeoutFolderId, outfitsId, "DetachTimeout", typeDefault = -1),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(106, 1), cofId, "Base Shape", assetType = 24, invType = 18, assetId = shapeId, flags = WearableType.SHAPE.code),
                MockGrid.MockInventoryItemSpec(UUID(106, 2), cofId, "Base Shirt", assetType = 24, invType = 18, assetId = baseShirtId, flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(UUID(106, 3), cofId, "Outer Shirt", assetType = 24, invType = 18, assetId = outerShirtId, flags = WearableType.SHIRT.code),
            )
            extraFolderItems[timeoutFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(outerShirtId, timeoutFolderId, "Outer Shirt", assetType = 5, invType = 18, assetId = outerShirtAssetId, flags = WearableType.SHIRT.code),
            )
        }

        val enteredCofRemoval = kotlinx.coroutines.CompletableDeferred<String>()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun purgeFolder(folderId: String): Boolean = true
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun renameItem(itemId: String, newName: String): String = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean {
                val _ = enteredCofRemoval.complete(itemId)
                kotlinx.coroutines.awaitCancellation()
            }

            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun createLink(
                folderId: String,
                targetId: String,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String = UUID.randomUUID().toString()
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-detach-cof-timeout-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.rlvaCofSyncTimeoutMs = 150L
                session.connect(login)
                session.setRlvaEnabled(true)

                // Sync two shirts so removing Outer Shirt leaves Base Shirt in a stackable slot,
                // engaging the pendingLayerOrderMutations guard during COF link removal.
                grid.sendAgentWearablesUpdate(
                    listOf(
                        WornWearable(WearableType.SHAPE, shapeId, shapeAssetId, "Base Shape"),
                        WornWearable(WearableType.SHIRT, baseShirtId, baseShirtAssetId, "Base Shirt"),
                        WornWearable(WearableType.SHIRT, outerShirtId, outerShirtAssetId, "Outer Shirt"),
                    ),
                )
                grid.awaitState(timeoutMs = 5_000L, what = "wearables synced with two shirts") {
                    session.wornWearables.value[WearableType.SHIRT]?.size == 2
                }

                // Override inventory repository so COF link deletion stalls indefinitely unless bounded by timeoutMs.
                val repo = InventoryRepository(aisClient = ais, udpDataSource = UdpInventoryDataSource())
                ViewerSession::class.java.getDeclaredField("inventoryRepoOverrideForTest").apply { isAccessible = true }.set(session, repo)

                val relayId = UUID.randomUUID()
                suspend fun awaitReply(channel: Int): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel $channel") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == channel }?.second
                }

                grid.sendOwnerSay(relayId, "Relay", "@detach:Outfits/DetachTimeout=force,getinvworn:Outfits=501")
                val stalledLinkId = kotlinx.coroutines.withTimeout(5_000L) { enteredCofRemoval.await() }
                assertEquals(UUID(106, 3).toString(), stalledLinkId)
                assertTrue(
                    "Layer-order mutation guard must be held while COF link removal is in flight",
                    session.pendingLayerOrderMutations.isNotEmpty(),
                )

                // Subsequent RLVa query on the sequential effects loop must reply promptly after rlvaCofSyncTimeoutMs.
                // Because remote COF link deletion timed out, the stale COF link remains until a later sync (reporting |30),
                // while local wornWearables has already removed Outer Shirt.
                val reply = awaitReply(501)
                assertEquals("|03,DetachTimeout|30", reply)

                // Outfit mutation lock must be released after timeout.
                val acquiredLock = kotlinx.coroutines.withTimeout(2_000L) {
                    session.withOutfitMutationLock { true }
                }
                assertTrue("withOutfitMutationLock must be released after COF sync timeout", acquiredLock)

                // Layer-order guard must be cleared in finally after timeout.
                assertTrue(
                    "pendingLayerOrderMutations must clear after rlvaCofSyncTimeoutMs timeout",
                    session.pendingLayerOrderMutations.isEmpty(),
                )
                assertEquals(
                    listOf(baseShirtId),
                    session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId },
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shared detach prefetches unloaded zero-flag AT_LINK wearables and fails closed on broken zero-flag links`(): Unit = runBlocking {
        val cofId = UUID(0, 230)
        val clothingId = UUID(0, 231)
        val bodyPartsId = UUID(0, 232)
        val rlvRootId = UUID(0, 233)
        val outfitsId = UUID(0, 234)
        val linkedId = UUID(0, 235)
        val brokenId = UUID(0, 236)

        val shapeId = UUID(111, 1)
        val shapeAssetId = UUID(112, 1)
        val shapeLinkId = UUID(113, 1)
        val shirtId = UUID(111, 2)
        val shirtAssetId = UUID(112, 2)
        val shirtLinkId = UUID(113, 2)
        val brokenTargetId = UUID(111, 3)
        val brokenLinkId = UUID(113, 3)

        val wornPackets = java.util.concurrent.CopyOnWriteArrayList<List<Pair<UUID, Int>>>()
        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            onUdpPacket = { pkt ->
                if (pkt.messageId == Msg.AgentIsNowWearing) {
                    wornPackets += decodeAgentIsNowWearing(pkt.body)
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(clothingId, MockGrid.INV_ROOT, "Clothing", typeDefault = 5),
                MockGrid.MockInventoryFolderSpec(bodyPartsId, MockGrid.INV_ROOT, "Body Parts", typeDefault = 13),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(linkedId, outfitsId, "Linked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(brokenId, outfitsId, "Broken", typeDefault = -1),
            )
            extraFolderItems[bodyPartsId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shapeId,
                    parentId = bodyPartsId,
                    name = "Base Shape",
                    assetType = 13,
                    invType = 18,
                    assetId = shapeAssetId,
                    flags = 0, // SHAPE
                ),
            )
            extraFolderItems[clothingId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shirtId,
                    parentId = clothingId,
                    name = "Zero-Flag Shirt",
                    assetType = 5,
                    invType = 18,
                    assetId = shirtAssetId,
                    flags = WearableType.SHIRT.code,
                ),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(114, 1), cofId, "Base Shape", assetType = 24, invType = 18, assetId = shapeId, flags = 0),
                MockGrid.MockInventoryItemSpec(UUID(114, 2), cofId, "Zero-Flag Shirt", assetType = 24, invType = 18, assetId = shirtId, flags = 0),
                // Stale COF link for an unresolved zero-flag wearable not present in wornWearables.
                MockGrid.MockInventoryItemSpec(UUID(114, 3), cofId, "Unknown Zero-Flag Wearable", assetType = 24, invType = 18, assetId = brokenTargetId, flags = 0),
            )
            // #RLV/Outfits/Linked contains zero-flag AT_LINK entries pointing into unloaded folders.
            extraFolderItems[linkedId] = listOf(
                MockGrid.MockInventoryItemSpec(shapeLinkId, linkedId, "Base Shape", assetType = 24, invType = 18, assetId = shapeId, flags = 0),
                MockGrid.MockInventoryItemSpec(shirtLinkId, linkedId, "Zero-Flag Shirt", assetType = 24, invType = 18, assetId = shirtId, flags = 0),
            )
            // #RLV/Outfits/Broken contains a broken zero-flag AT_LINK whose target does not exist on the server.
            extraFolderItems[brokenId] = listOf(
                MockGrid.MockInventoryItemSpec(brokenLinkId, brokenId, "Unknown Zero-Flag Wearable", assetType = 24, invType = 18, assetId = brokenTargetId, flags = 0),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-detach-link-prefetch-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                grid.sendAgentWearablesUpdate(
                    listOf(
                        WornWearable(WearableType.SHAPE, shapeId, shapeAssetId, "Base Shape"),
                        WornWearable(WearableType.SHIRT, shirtId, shirtAssetId, "Zero-Flag Shirt"),
                    ),
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "initial wearables synced") {
                    session.wornWearables.value.takeIf { WearableType.SHIRT in it && WearableType.SHAPE in it }
                }
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                suspend fun awaitReply(channel: Int): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel $channel") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == channel }?.second
                }

                // 1. @detach:Outfits/Linked=force prefetches targets via FetchInventory2 without opening source folders,
                //    removes unlocked zero-flag shirt via AgentIsNowWearing, keeps mandatory shape intact, and removes shirt COF link.
                grid.sendOwnerSay(relayId, "Relay", "@detach:Outfits/Linked=force,getinvworn:Outfits=403")
                val replyAfterLinkedDetach = awaitReply(403)
                assertTrue("Shirt target must be prefetched via FetchInventory2", shirtId in grid.inventoryItemRequests)
                assertTrue("Shape target must be prefetched via FetchInventory2", shapeId in grid.inventoryItemRequests)
                assertFalse("Clothing folder must remain unopened", clothingId in grid.inventoryFolderRequests)
                assertFalse("Body Parts folder must remain unopened", bodyPartsId in grid.inventoryFolderRequests)
                assertNull("Zero-flag linked shirt must be removed from wornWearables", session.wornWearables.value[WearableType.SHIRT])
                assertEquals(shapeId, session.wornWearables.value[WearableType.SHAPE]?.singleOrNull()?.itemId)
                assertTrue("AgentIsNowWearing must be sent for shirt removal", wornPackets.isNotEmpty())
                val lastWorn = wornPackets.last()
                assertTrue(shapeId to WearableType.SHAPE.code in lastWorn)
                assertFalse(lastWorn.any { (id, _) -> id == shirtId })
                val cofTargetsAfterLinked = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Shirt COF link must be removed", shirtId in cofTargetsAfterLinked)
                assertTrue("Shape COF link must remain intact", shapeId in cofTargetsAfterLinked)
                assertTrue("Linked folder must report partial worn (only shape remains): $replyAfterLinkedDetach", replyAfterLinkedDetach.contains("Linked|20"))

                // 2. @detach:Outfits/Broken=force on a broken zero-flag AT_LINK not in wornWearables must fail closed
                //    without deleting its COF link or sending AgentIsNowWearing.
                val wornPacketsBeforeBroken = wornPackets.size
                grid.sendOwnerSay(relayId, "Relay", "@detach:Outfits/Broken=force,getinvworn:Outfits=404")
                val replyAfterBrokenDetach = awaitReply(404)
                assertEquals("Broken zero-flag link detach must not send AgentIsNowWearing", wornPacketsBeforeBroken, wornPackets.size)
                val cofTargetsAfterBroken = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertTrue("Broken zero-flag wearable COF link must fail closed and remain intact", brokenTargetId in cofTargetsAfterBroken)
                assertTrue("Broken folder must still report worn in getinvworn: $replyAfterBrokenDetach", replyAfterBrokenDetach.contains("Broken|30"))

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shared detach on attachment-only folder does not block on wearables sync`(): Unit = runBlocking {
        val cofId = UUID(0, 240)
        val rlvRootId = UUID(0, 241)
        val outfitsId = UUID(0, 242)
        val attachmentsOnlyId = UUID(0, 243)

        val cuffId = UUID(121, 1)

        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(attachmentsOnlyId, outfitsId, "Cuffs", typeDefault = -1),
            )
            extraFolderItems[cofId] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(122, 1), cofId, "Wrist Cuff", assetType = 24, invType = 6, assetId = cuffId),
            )
            extraFolderItems[attachmentsOnlyId] = listOf(
                MockGrid.MockInventoryItemSpec(cuffId, attachmentsOnlyId, "Wrist Cuff", assetType = 6, invType = 6, assetId = UUID(123, 1)),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-detach-attachonly-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                // Set a long wearables sync timeout; attachment-only folder must not wait on it.
                session.rlvaWearablesSyncTimeoutMs = 10_000L
                session.connect(login)
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                val startMs = System.currentTimeMillis()
                grid.sendOwnerSay(relayId, "Relay", "@detachall:Outfits/Cuffs=force,getinvworn:Outfits=405")
                val reply = grid.awaitState(timeoutMs = 3_000L, what = "reply on channel 405") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 405 }?.second
                }
                val elapsedMs = System.currentTimeMillis() - startMs
                assertEquals("|01,Cuffs|10", reply)
                assertTrue("Attachment-only detach must not block on rlvaWearablesSyncTimeoutMs (elapsed=${elapsedMs}ms)", elapsedMs < 3_000L)
                val cofTargets = session.inventory.value.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                assertFalse("Cuff COF link must be removed", cuffId in cofTargets)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `setsphere params support y rem clears getstatus reporting deterministic merge camdraw mapping and unsupported audit`() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.fromString("11111111-0000-4000-8000-000000000001")

        // =n sphere parameters appear in @getstatus and configure visionSphereState.
        val _ = rlva.processCommand(
            collarId,
            "Collar",
            "@setsphere=n,setsphere_distmin:1.5=n,setsphere_distmax:4.5=add,setsphere_valuemin:0.2=n,setsphere_valuemax:0.9=n,setsphere_tint:0.5/0.25/0.1=n,setsphere_mode:2=n",
        )
        val statusEffects = rlva.processCommand(collarId, "Collar", "@getstatus=77")
        val statusReply = (statusEffects.single() as RlvaEffect.ReplyOnChannel).message
        assertTrue(statusReply.contains("setsphere"))
        assertTrue(statusReply.contains("setsphere_distmin:1.5"))
        assertTrue(statusReply.contains("setsphere_distmax:4.5"))
        assertTrue(statusReply.contains("setsphere_tint:0.5/0.25/0.1"))
        assertTrue(statusReply.contains("setsphere_mode:2"))

        val configured = rlva.visionSphereState()
        assertTrue(configured.active)
        assertEquals(1.5f, configured.distMinMeters, 1e-4f)
        assertEquals(4.5f, configured.distMaxMeters, 1e-4f)
        assertEquals(0.2f, configured.valueMin, 1e-4f)
        assertEquals(0.9f, configured.valueMax, 1e-4f)
        assertEquals(0.5f, configured.tintRed, 1e-4f)
        assertEquals(0.25f, configured.tintGreen, 1e-4f)
        assertEquals(0.1f, configured.tintBlue, 1e-4f)
        assertEquals(2, configured.mode)

        // =y and =rem reset individual sphere parameters and remove them from @getstatus.
        val _ = rlva.processCommand(
            collarId,
            "Collar",
            "@setsphere_distmax:4.5=y,setsphere_tint=rem,setsphere_mode:2=y,setsphere_valuemin=rem",
        )
        val afterClear = rlva.visionSphereState()
        assertTrue(afterClear.active)
        assertEquals(1.5f, afterClear.distMinMeters, 1e-4f)
        assertEquals(RlvaVisionSphereState.DEFAULT_DIST_MAX, afterClear.distMaxMeters, 1e-4f)
        assertEquals(0f, afterClear.valueMin, 1e-4f)
        assertEquals(0.9f, afterClear.valueMax, 1e-4f)
        assertEquals(0f, afterClear.tintRed, 1e-4f)
        assertEquals(0f, afterClear.tintGreen, 1e-4f)
        assertEquals(0f, afterClear.tintBlue, 1e-4f)
        assertEquals(0, afterClear.mode)

        val updatedStatus = (rlva.processCommand(collarId, "Collar", "@getstatus=78").single() as RlvaEffect.ReplyOnChannel).message
        assertFalse(updatedStatus.contains("setsphere_distmax"))
        assertFalse(updatedStatus.contains("setsphere_tint"))
        assertFalse(updatedStatus.contains("setsphere_mode"))
        assertFalse(updatedStatus.contains("setsphere_valuemin"))
        assertTrue(updatedStatus.contains("setsphere_distmin:1.5"))

        // Multi-object visionSphereState merging is deterministic regardless of insertion order.
        val objLow = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val objHigh = UUID.fromString("ffffffff-0000-4000-8000-000000000002")
        val engineA = RlvaEngine(enabled = true)
        val _ = engineA.processCommand(objLow, "Low", "@setsphere=n,setsphere_tint:1/0/0=n,setsphere_mode:1=n")
        val _ = engineA.processCommand(objHigh, "High", "@setsphere=n,setsphere_tint:0/0/1=n,setsphere_mode:2=n")

        val engineB = RlvaEngine(enabled = true)
        val _ = engineB.processCommand(objHigh, "High", "@setsphere=n,setsphere_tint:0/0/1=n,setsphere_mode:2=n")
        val _ = engineB.processCommand(objLow, "Low", "@setsphere=n,setsphere_tint:1/0/0=n,setsphere_mode:1=n")

        assertEquals(engineA.visionSphereState(), engineB.visionSphereState())
        assertEquals(0f, engineA.visionSphereState().tintRed, 1e-4f)
        assertEquals(1f, engineA.visionSphereState().tintBlue, 1e-4f)
        assertEquals(2, engineA.visionSphereState().mode)

        // Legacy @camdraw* commands map into visionSphereState with =n/=add/=y/=rem.
        val camDrawEngine = RlvaEngine(enabled = true)
        val hoodId = UUID.randomUUID()
        val _ = camDrawEngine.processCommand(
            hoodId,
            "Hood",
            "@camdrawmin:1.0=n,camdrawmax:6.0=add,camdrawalphamin:0.15=n,camdrawalphamax:0.75=add,camdrawcolor:0.2;0.4;0.6=n",
        )
        val camDrawState = camDrawEngine.visionSphereState()
        assertTrue(camDrawState.active)
        assertEquals(1.0f, camDrawState.distMinMeters, 1e-4f)
        assertEquals(6.0f, camDrawState.distMaxMeters, 1e-4f)
        assertEquals(0.15f, camDrawState.valueMin, 1e-4f)
        assertEquals(0.75f, camDrawState.valueMax, 1e-4f)
        assertEquals(0.2f, camDrawState.tintRed, 1e-4f)
        assertEquals(0.4f, camDrawState.tintGreen, 1e-4f)
        assertEquals(0.6f, camDrawState.tintBlue, 1e-4f)

        val _ = camDrawEngine.processCommand(
            hoodId,
            "Hood",
            "@camdrawmin=y,camdrawmax=rem,camdrawalphamin=y,camdrawalphamax=rem,camdrawcolor=y",
        )
        assertFalse(camDrawEngine.visionSphereState().active)

        // Supported CAMERA_AND_VISION commands log APPLIED and expose live queries.
        val camEngine = RlvaEngine(enabled = true)
        val relayId = UUID.randomUUID()
        val _ = camEngine.processCommand(relayId, "Relay", "@camavdist:5=n,camtextures=n,setcam=n")
        assertEquals(3, camEngine.activeCount)
        assertEquals(5f, camEngine.maxAvatarVisibleDistanceMeters() ?: -1f, 1e-4f)
        assertEquals(true, camEngine.cameraTextureOverride()?.active)
        assertTrue(camEngine.isSetCamRestricted())
        assertFalse(camEngine.canUnlockCamera())
        val audit = camEngine.auditLog()
        assertEquals(3, audit.size)
        assertTrue(audit.all { it.outcome == RlvaAuditOutcome.APPLIED })
        assertTrue(audit.all { it.category == RlvaCommandCategory.CAMERA_AND_VISION })
    }

    @Test
    fun `bulk wear and attach preserve RLV link UUIDs under attach attachall and sharedwear locks`(): Unit = runBlocking {
        val cofId = UUID(0, 260)
        val clothingId = UUID(0, 261)
        val objectsId = UUID(0, 262)
        val rlvRootId = UUID(0, 263)
        val outfitsId = UUID(0, 264)
        val lockedId = UUID(0, 265)

        val shapeId = UUID(131, 1)
        val shapeAssetId = UUID(132, 1)
        val shirtTargetId = UUID(131, 2)
        val shirtAssetId = UUID(132, 2)
        val cuffTargetId = UUID(131, 3)
        val cuffAssetId = UUID(132, 3)

        val shirtLinkId = UUID(133, 2)
        val cuffLinkId = UUID(133, 3)

        val rezAttachmentPackets = java.util.Collections.synchronizedList(mutableListOf<UUID>())
        val wornPackets = java.util.Collections.synchronizedList(mutableListOf<List<Pair<UUID, Int>>>())

        val grid = MockGrid().apply {
            onUdpPacket = { pkt ->
                when (pkt.messageId) {
                    Msg.AgentIsNowWearing -> wornPackets += decodeAgentIsNowWearing(pkt.body)

                    Msg.RezSingleAttachmentFromInv -> {
                        val r = WireReader(pkt.body)
                        val _ = r.uuid() // AgentID
                        val _ = r.uuid() // SessionID
                        rezAttachmentPackets += r.uuid() // ItemID
                    }
                }
            }
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(clothingId, MockGrid.INV_ROOT, "Clothing", typeDefault = 5),
                MockGrid.MockInventoryFolderSpec(objectsId, MockGrid.INV_ROOT, "Objects", typeDefault = 6),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedId, outfitsId, "Locked", typeDefault = -1),
            )
            // Target items live outside #RLV (in Clothing and Objects).
            extraFolderItems[clothingId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shirtTargetId,
                    parentId = clothingId,
                    name = "Silk Shirt",
                    assetType = 5,
                    invType = 18,
                    assetId = shirtAssetId,
                    flags = WearableType.SHIRT.code,
                ),
            )
            extraFolderItems[objectsId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = cuffTargetId,
                    parentId = objectsId,
                    name = "Wrist Cuff",
                    assetType = 6,
                    invType = 6,
                    assetId = cuffAssetId,
                ),
            )
            // Links live inside #RLV/Outfits/Locked and point to targets outside #RLV.
            extraFolderItems[lockedId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shirtLinkId,
                    parentId = lockedId,
                    name = "Silk Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = shirtTargetId,
                    flags = WearableType.SHIRT.code,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = cuffLinkId,
                    parentId = lockedId,
                    name = "Wrist Cuff",
                    assetType = 24,
                    invType = 6,
                    assetId = cuffTargetId,
                ),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-bulk-link-lock-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.agentPosition.awaitStateValue(timeoutMs = 5_000L, what = "agent position") { it }
                grid.sendAgentWearablesUpdate(
                    listOf(WornWearable(WearableType.SHAPE, shapeId, shapeAssetId, "Base Shape")),
                )
                val _ = session.wornWearables.awaitState(timeoutMs = 5_000L, what = "initial wearables synced") {
                    WearableType.SHAPE in it
                }
                session.setRlvaEnabled(true)

                // Load both the #RLV folder containing the links and the target folders outside #RLV.
                session.fetchInventoryFolder(clothingId)
                session.fetchInventoryFolder(objectsId)
                session.fetchInventoryFolder(lockedId)
                val lockedItems = session.inventory.value.items[lockedId].orEmpty()
                val shirtLink = lockedItems.first { it.id == shirtLinkId }
                val cuffLink = lockedItems.first { it.id == cuffLinkId }

                val collarId = UUID.randomUUID()
                val lockCommands = listOf(
                    "@attach:Outfits/Locked=n",
                    "@attachall:Outfits=n",
                    "@sharedwear=n",
                )

                for (lockCmd in lockCommands) {
                    val _ = session.rlva.processCommand(collarId, "Collar", "@clear")
                    val _ = session.rlva.processCommand(collarId, "Collar", lockCmd)
                    val wornBefore = wornPackets.size
                    val rezBefore = rezAttachmentPackets.size

                    // 1. Bulk wear/attach of both links must be blocked by the #RLV folder lock.
                    val bulkResult = session.wearOrAddItemsBulkAsync(listOf(shirtLink, cuffLink))
                    assertEquals("Bulk wear should allow 0 items under $lockCmd", 0, bulkResult.succeeded)
                    assertEquals("Bulk wear should block both links under $lockCmd", 2, bulkResult.failed)
                    assertEquals(setOf(shirtLinkId, cuffLinkId), bulkResult.failedIds)
                    assertTrue(
                        "All bulk failures must be BlockedByRlva under $lockCmd: ${bulkResult.outfitFailures}",
                        bulkResult.outfitFailures.all { it is OutfitActionResult.BlockedByRlva },
                    )

                    // 2. Direct attachInventoryItemResult on a wearable link must be blocked by the #RLV folder lock.
                    val attachWearableResult = session.attachInventoryItemResult(shirtLink, attachmentPt = 0, add = true)
                    assertTrue(
                        "attachInventoryItemResult on wearable link must be BlockedByRlva under $lockCmd, got $attachWearableResult",
                        attachWearableResult is OutfitActionResult.BlockedByRlva,
                    )

                    // 3. Direct wearItemResult on an attachment link must also preserve sourceItemId and be blocked.
                    val wearAttachmentResult = session.wearItemResult(cuffLink, replace = false)
                    assertTrue(
                        "wearItemResult on attachment link must be BlockedByRlva under $lockCmd, got $wearAttachmentResult",
                        wearAttachmentResult is OutfitActionResult.BlockedByRlva,
                    )

                    assertEquals("No AgentIsNowWearing packet may be sent under $lockCmd", wornBefore, wornPackets.size)
                    assertEquals("No RezSingleAttachmentFromInv packet may be sent under $lockCmd", rezBefore, rezAttachmentPackets.size)
                    assertNull("Shirt must not be worn under $lockCmd", session.wornWearables.value[WearableType.SHIRT])
                }

                // 4. Clearing the RLVa lock restores normal bulk wear, wearable-link attach, and attachment-link wear.
                val _ = session.rlva.processCommand(collarId, "Collar", "@clear")
                val unlockedBulk = session.wearOrAddItemsBulkAsync(listOf(shirtLink, cuffLink))
                assertEquals("Unlocked bulk wear should succeed for both links", 2, unlockedBulk.succeeded)
                assertEquals(0, unlockedBulk.failed)
                assertTrue(
                    "Unlocked wearable link must update wornWearables",
                    session.wornWearables.value[WearableType.SHIRT]?.any { it.itemId == shirtTargetId } == true,
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "RezSingleAttachmentFromInv for cuff target") {
                    cuffTargetId.takeIf { it in rezAttachmentPackets }
                }

                val unlockedAttachWearable = session.attachInventoryItemResult(shirtLink, attachmentPt = 0, add = true)
                assertTrue(
                    "Unlocked attachInventoryItemResult on wearable link should succeed, got $unlockedAttachWearable",
                    unlockedAttachWearable.isSuccess,
                )
                val unlockedWearAttachment = session.wearItemResult(cuffLink, replace = false)
                assertTrue(
                    "Unlocked wearItemResult on attachment link should succeed, got $unlockedWearAttachment",
                    unlockedWearAttachment.isSuccess,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `viewtexture restriction toggles canViewTexture reports in getstatus and respects enabled state`() {
        val rlva = RlvaEngine(enabled = true)
        val controllerId = UUID.randomUUID()

        assertTrue("Expected canViewTexture() to default to true", rlva.canViewTexture())

        val _ = rlva.processCommand(controllerId, "Blindfold", "@viewtexture=n", timestampMs = 1_000L)
        assertFalse("Expected @viewtexture=n to block texture viewing", rlva.canViewTexture())
        assertEquals(RlvaAuditOutcome.APPLIED, rlva.auditLog().first().outcome)
        assertEquals("@viewtexture=n", rlva.auditLog().first().rawCommand)

        val statusEffects = rlva.processCommand(controllerId, "Blindfold", "@getstatus=4242", timestampMs = 1_500L)
        val statusReply = statusEffects.filterIsInstance<RlvaEffect.ReplyOnChannel>().single()
        assertEquals(4242, statusReply.channel)
        assertTrue("Expected @getstatus to include viewtexture, got ${statusReply.message}", statusReply.message.contains("viewtexture"))

        // Disabling RLVa restores texture viewing immediately without mutating restrictions.
        rlva.enabled = false
        assertTrue("Expected disabled RLVa engine to allow texture viewing", rlva.canViewTexture())
        rlva.enabled = true
        assertFalse("Expected re-enabled RLVa engine to restore @viewtexture=n lock", rlva.canViewTexture())

        // @viewtexture=y releases the restriction.
        val _ = rlva.processCommand(controllerId, "Blindfold", "@viewtexture=y", timestampMs = 2_000L)
        assertTrue("Expected @viewtexture=y to release texture viewing", rlva.canViewTexture())

        // Re-apply and verify @clear also releases it.
        val _ = rlva.processCommand(controllerId, "Blindfold", "@viewtexture=n", timestampMs = 2_500L)
        assertFalse(rlva.canViewTexture())
        val _ = rlva.processCommand(controllerId, "Blindfold", "@clear", timestampMs = 3_000L)
        assertTrue("Expected @clear to release @viewtexture=n", rlva.canViewTexture())
    }

    @Test
    fun `filtered clear multi-value sphere releases and multi-object tint mode merges preserve expected state`() {
        val rlva = RlvaEngine(enabled = true)

        // 1. Filtered @clear matching a substring of "setsphere" must not wipe unrelated @camdraw* sphere params.
        val camObj = UUID.fromString("00000000-0000-0000-0000-000000000010")
        val _ = rlva.processCommand(
            camObj,
            "CamHud",
            "@camdrawmin:2.0=n,camdrawmax:8.0=n,camdrawcolor:0.2/0.4/0.6=n",
        )
        val _ = rlva.processCommand(camObj, "CamHud", "@clear=s")
        val afterUnrelatedClear = rlva.visionSphereState()
        assertTrue(afterUnrelatedClear.active)
        assertEquals(2.0f, afterUnrelatedClear.distMinMeters, 1e-4f)
        assertEquals(8.0f, afterUnrelatedClear.distMaxMeters, 1e-4f)
        assertEquals(0.2f, afterUnrelatedClear.tintRed, 1e-4f)
        assertEquals(0.4f, afterUnrelatedClear.tintGreen, 1e-4f)
        assertEquals(0.6f, afterUnrelatedClear.tintBlue, 1e-4f)
        val _ = rlva.processCommand(camObj, "CamHud", "@clear")
        assertFalse(rlva.visionSphereState().active)

        // 2. Multi-value sphere param releases recompute remaining values before falling back to defaults.
        val multiObj = UUID.fromString("00000000-0000-0000-0000-000000000020")
        val _ = rlva.processCommand(
            multiObj,
            "Blindfold",
            "@setsphere=n,setsphere_distmax:7.0=n,setsphere_distmax:3.0=n,setsphere_distmin:2.0=n,setsphere_distmin:0.5=n,setsphere_valuemin:0.2=n,setsphere_valuemin:0.5=n,setsphere_tint:1/0/0=n,setsphere_tint:0/1/0=n,setsphere_mode:1=n,setsphere_mode:2=n",
        )
        val _ = rlva.processCommand(
            multiObj,
            "Blindfold",
            "@setsphere_distmax:3.0=y,setsphere_distmin:0.5=y,setsphere_valuemin:0.5=y,setsphere_tint:0/1/0=y,setsphere_mode:2=y",
        )
        val afterSingleRelease = rlva.visionSphereState()
        assertTrue(afterSingleRelease.active)
        assertEquals(7.0f, afterSingleRelease.distMaxMeters, 1e-4f)
        assertEquals(2.0f, afterSingleRelease.distMinMeters, 1e-4f)
        assertEquals(0.2f, afterSingleRelease.valueMin, 1e-4f)
        assertEquals(1.0f, afterSingleRelease.tintRed, 1e-4f)
        assertEquals(0.0f, afterSingleRelease.tintGreen, 1e-4f)
        assertEquals(0.0f, afterSingleRelease.tintBlue, 1e-4f)
        assertEquals(1, afterSingleRelease.mode)

        // Filtered @clear targeting one remaining value still preserves the rest of the object's sphere params.
        val _ = rlva.processCommand(multiObj, "Blindfold", "@clear=distmax")
        val afterDistMaxClear = rlva.visionSphereState()
        assertTrue(afterDistMaxClear.active)
        assertEquals(RlvaVisionSphereState.DEFAULT_DIST_MAX, afterDistMaxClear.distMaxMeters, 1e-4f)
        assertEquals(2.0f, afterDistMaxClear.distMinMeters, 1e-4f)
        assertEquals(1.0f, afterDistMaxClear.tintRed, 1e-4f)
        assertEquals(1, afterDistMaxClear.mode)

        val _ = rlva.processCommand(multiObj, "Blindfold", "@clear=setsphere")
        assertFalse(rlva.visionSphereState().active)

        // 3. Multi-object merge must not overwrite explicit tint/mode from an earlier object with defaults from a later object.
        val objLow = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val objHigh = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff")
        val _ = rlva.processCommand(objLow, "TintedHood", "@setsphere=n,setsphere_tint:0.8/0.2/0.1=n,setsphere_mode:2=n")
        val _ = rlva.processCommand(objHigh, "DistanceLimiter", "@setsphere=n,setsphere_distmax:4.0=n")
        val merged = rlva.visionSphereState()
        assertTrue(merged.active)
        assertEquals(4.0f, merged.distMaxMeters, 1e-4f)
        assertEquals(0.8f, merged.tintRed, 1e-4f)
        assertEquals(0.2f, merged.tintGreen, 1e-4f)
        assertEquals(0.1f, merged.tintBlue, 1e-4f)
        assertEquals(2, merged.mode)

        // Explicit tint/mode on the later object overrides the earlier object deterministically.
        val _ = rlva.processCommand(objHigh, "DistanceLimiter", "@setsphere_tint:0/0/0=n,setsphere_mode:0=n")
        val overridden = rlva.visionSphereState()
        assertEquals(0.0f, overridden.tintRed, 1e-4f)
        assertEquals(0.0f, overridden.tintGreen, 1e-4f)
        assertEquals(0.0f, overridden.tintBlue, 1e-4f)
        assertEquals(0, overridden.mode)
    }

    @Test
    fun `tpto parses 4-part region coordinates and audits malformed commands as unsupported`() {
        val rlva = RlvaEngine(enabled = true)
        val relayId = UUID.randomUUID()

        val validEffects = rlva.processCommand(
            relayId,
            "Relay",
            "@tpto:Sandbox Cordova/128/64/25=force,tpto:Sandbox/10/20/30;1.5=force",
        )
        assertEquals(
            listOf(
                RlvaEffect.ForceTeleportByName("Sandbox Cordova", 128f, 64f, 25f, sourceObjectId = relayId),
                RlvaEffect.ForceTeleportByName("Sandbox", 10f, 20f, 30f, sourceObjectId = relayId),
            ),
            validEffects,
        )
        assertTrue(rlva.auditLog().take(2).all { it.outcome == RlvaAuditOutcome.APPLIED })

        rlva.clearAuditLog()
        val malformedCommands = listOf(
            "@tpto:bad/coords=force",
            "@tpto:/128/128/25=force",
            "@tpto:Sandbox/abc/128/25=force",
            "@tpto:Sandbox/-1/128/25=force",
            "@tpto:Sandbox/128/128/25=n",
        )
        for (cmd in malformedCommands) {
            val effects = rlva.processCommand(relayId, "Relay", cmd)
            assertTrue("Malformed $cmd must not emit effects", effects.isEmpty())
        }
        val audit = rlva.auditLog()
        assertEquals(malformedCommands.size, audit.size)
        assertTrue(
            "All malformed @tpto commands must be audited as UNSUPPORTED, got ${audit.map { it.outcome }}",
            audit.all { it.outcome == RlvaAuditOutcome.UNSUPPORTED },
        )
    }

    @Test
    fun `RlvaEngine shared folder policy separates USER sharedwear sharedunwear from SCRIPT explicit folder locks`() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val relayId = UUID.randomUUID()

        // Global @sharedwear=n and @sharedunwear=n block USER origin and inventory lock queries,
        // while allowing SCRIPT origin.
        val _ = rlva.processCommand(collarId, "Collar", "@sharedwear=n,sharedunwear=n")
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal"))
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal", RlvaMutationOrigin.USER))
        assertTrue(rlva.canAttachSharedFolder("Outfits/Formal", RlvaMutationOrigin.SCRIPT))
        assertFalse(rlva.canDetachSharedFolder("Outfits/Formal"))
        assertFalse(rlva.canDetachSharedFolder("Outfits/Formal", RlvaMutationOrigin.USER))
        assertTrue(rlva.canDetachSharedFolder("Outfits/Formal", RlvaMutationOrigin.SCRIPT))
        assertFalse(rlva.canDetachSharedFolderExcluding("Outfits/Formal", setOf(relayId), RlvaMutationOrigin.USER))
        assertTrue(rlva.canDetachSharedFolderExcluding("Outfits/Formal", setOf(relayId), RlvaMutationOrigin.SCRIPT))
        assertTrue(rlva.isFolderLocked("Outfits/Formal"))
        assertTrue(rlva.hasAnySharedFolderLock())

        // Per-prefix @sharedwear:<prefix>=n and @sharedunwear:<prefix>=n also apply only to USER origin.
        val _ = rlva.processCommand(collarId, "Collar", "@clear")
        val _ = rlva.processCommand(collarId, "Collar", "@sharedwear:Outfits=n,sharedunwear:Outfits=n")
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal", RlvaMutationOrigin.USER))
        assertTrue(rlva.canAttachSharedFolder("Outfits/Formal", RlvaMutationOrigin.SCRIPT))
        assertFalse(rlva.canDetachSharedFolder("Outfits/Formal", RlvaMutationOrigin.USER))
        assertTrue(rlva.canDetachSharedFolder("Outfits/Formal", RlvaMutationOrigin.SCRIPT))
        assertTrue(rlva.isFolderLocked("Outfits/Formal"))
        assertTrue(rlva.hasAnySharedFolderLock())

        // Explicit bare and per-folder attach/detach locks apply to BOTH USER and SCRIPT origins.
        val _ = rlva.processCommand(collarId, "Collar", "@clear")
        val _ = rlva.processCommand(collarId, "Collar", "@attach:Outfits/Locked=n,detach:Outfits/Locked=n")
        assertFalse(rlva.canAttachSharedFolder("Outfits/Locked", RlvaMutationOrigin.USER))
        assertFalse(rlva.canAttachSharedFolder("Outfits/Locked", RlvaMutationOrigin.SCRIPT))
        assertFalse(rlva.canDetachSharedFolder("Outfits/Locked", RlvaMutationOrigin.USER))
        assertFalse(rlva.canDetachSharedFolder("Outfits/Locked", RlvaMutationOrigin.SCRIPT))
        assertTrue(rlva.canAttachSharedFolder("Outfits/Locked/Sub", RlvaMutationOrigin.SCRIPT))
        assertTrue(rlva.canDetachSharedFolder("Outfits/Locked/Sub", RlvaMutationOrigin.SCRIPT))

        val _ = rlva.processCommand(collarId, "Collar", "@clear")
        val _ = rlva.processCommand(collarId, "Collar", "@attachall:Outfits=n,detachall:Outfits=n")
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal", RlvaMutationOrigin.USER))
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal", RlvaMutationOrigin.SCRIPT))
        assertFalse(rlva.canDetachSharedFolder("Outfits/Formal", RlvaMutationOrigin.USER))
        assertFalse(rlva.canDetachSharedFolder("Outfits/Formal", RlvaMutationOrigin.SCRIPT))
        assertTrue(rlva.canDetachSharedFolderExcluding("Outfits/Formal", setOf(collarId), RlvaMutationOrigin.SCRIPT))
        assertFalse(rlva.canDetachSharedFolderExcluding("Outfits/Formal", setOf(relayId), RlvaMutationOrigin.SCRIPT))

        val _ = rlva.processCommand(collarId, "Collar", "@clear")
        val _ = rlva.processCommand(collarId, "Collar", "@attachover=n")
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal", RlvaMutationOrigin.USER))
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal", RlvaMutationOrigin.SCRIPT))

        val _ = rlva.processCommand(collarId, "Collar", "@clear")
        val _ = rlva.processCommand(collarId, "Collar", "@attachallover:Outfits=n")
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal", RlvaMutationOrigin.USER))
        assertFalse(rlva.canAttachSharedFolder("Outfits/Formal", RlvaMutationOrigin.SCRIPT))
    }

    @Test
    fun `scripted attachover attachall attachallover detachall remoutfit remattach detachme succeed under sharedwear and sharedunwear while manual InventoryRlvaGuard stays blocked`(): Unit = runBlocking {
        val cofId = UUID(0, 46)
        val rlvRootId = UUID(0, 910)
        val outfitsId = UUID(0, 911)
        val formalId = UUID(0, 912)
        val casualId = UUID(0, 913)
        val lockedId = UUID(0, 914)

        val formalShirtId = UUID(91, 1)
        val casualShirtId = UUID(91, 2)
        val lockedShirtId = UUID(91, 3)
        val formalBraceletId = UUID(91, 4)
        val casualBraceletId = UUID(91, 5)

        val grid = MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(formalId, outfitsId, "Formal", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(casualId, outfitsId, "Casual", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedId, outfitsId, "Locked", typeDefault = -1),
            )
            extraFolderItems[formalId] = listOf(
                MockGrid.MockInventoryItemSpec(formalShirtId, formalId, "Formal Shirt", assetType = 5, invType = 18, assetId = UUID(92, 1), flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(formalBraceletId, formalId, "Formal Bracelet", assetType = 6, invType = 6, assetId = UUID(92, 4)),
            )
            extraFolderItems[casualId] = listOf(
                MockGrid.MockInventoryItemSpec(casualShirtId, casualId, "Casual Shirt", assetType = 5, invType = 18, assetId = UUID(92, 2), flags = WearableType.SHIRT.code),
                MockGrid.MockInventoryItemSpec(casualBraceletId, casualId, "Casual Bracelet", assetType = 6, invType = 6, assetId = UUID(92, 5)),
            )
            extraFolderItems[lockedId] = listOf(
                MockGrid.MockInventoryItemSpec(lockedShirtId, lockedId, "Locked Shirt", assetType = 5, invType = 18, assetId = UUID(92, 3), flags = WearableType.SHIRT.code),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-origin-e2e-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(rlvRootId)
                session.fetchInventoryFolder(outfitsId)
                session.fetchInventoryFolder(formalId)
                session.fetchInventoryFolder(casualId)
                session.fetchInventoryFolder(lockedId)
                session.wornWearablesStore.seedForTest(emptyMap(), syncedFromServer = true)

                suspend fun awaitChannel(ch: Int): String = grid.awaitState(timeoutMs = 5_000L, what = "reply on $ch") { g ->
                    g.chatMessagesWithChannel.lastOrNull { it.first == ch }?.second
                }

                val collarId = UUID.randomUUID()
                val guard = InventoryRlvaGuard(session.rlva)

                // Lock manual #RLV wearing and unwearing with @sharedwear=n, @sharedunwear=n, @sharedunwear:Outfits=n.
                grid.sendOwnerSay(collarId, "Collar", "@sharedwear=n,sharedunwear=n,sharedunwear:Outfits=n,detach:Outfits/Locked=n,getinvworn:Outfits=700")
                val _ = awaitChannel(700)

                // InventoryRlvaGuard still blocks manual folder rename, move, and delete under @sharedwear/@sharedunwear.
                val inv = session.inventory.value
                assertFalse(guard.canMutateFolder(inv, formalId, InventoryRlvaGuard.FolderMutationAction.RENAME).isAllowed)
                assertFalse(guard.canMutateFolder(inv, formalId, InventoryRlvaGuard.FolderMutationAction.DELETE).isAllowed)
                assertFalse(guard.canMutateFolder(inv, formalId, InventoryRlvaGuard.FolderMutationAction.MOVE, destinationFolderId = MockGrid.INV_ROOT).isAllowed)

                // 1. @attachall:Outfits=force and @attachallover:Outfits=force equip wearables & attachments despite @sharedwear=n/@sharedunwear=n.
                grid.sendOwnerSay(collarId, "Collar", "@attachall:Outfits=force,getinvworn:Outfits=701")
                val _ = awaitChannel(701)
                assertTrue(formalBraceletId in session.wornItemIdsSnapshot())
                assertTrue(casualBraceletId in session.wornItemIdsSnapshot())

                grid.sendOwnerSay(collarId, "Collar", "@attachover:Outfits/Formal=force,getinvworn:Outfits=702")
                val _ = awaitChannel(702)
                assertTrue(formalShirtId in session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId })

                grid.sendOwnerSay(collarId, "Collar", "@attachallover:Outfits/Casual=force,getinvworn:Outfits=703")
                val _ = awaitChannel(703)
                assertTrue(casualShirtId in session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId })

                // 2. @detachall:Outfits=force detaches unlocked folders under @sharedunwear=n/@sharedunwear:Outfits=n
                // while keeping Locked shirt intact because @detach:Outfits/Locked=n is active.
                grid.sendOwnerSay(collarId, "Collar", "@detachall:Outfits=force,getinvworn:Outfits=704")
                val _ = awaitChannel(704)
                assertFalse(formalBraceletId in session.wornItemIdsSnapshot())
                assertFalse(casualBraceletId in session.wornItemIdsSnapshot())
                assertEquals(listOf(lockedShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })

                // 3. @remoutfit=force strips unlocked #RLV clothing under @sharedunwear=n while keeping @detach:Outfits/Locked=n intact.
                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHIRT to listOf(
                            WornWearable(WearableType.SHIRT, formalShirtId, UUID(92, 1), "Formal Shirt"),
                            WornWearable(WearableType.SHIRT, lockedShirtId, UUID(92, 3), "Locked Shirt"),
                        ),
                    ),
                    syncedFromServer = true,
                )
                grid.sendOwnerSay(collarId, "Collar", "@remoutfit=force,getoutfit:shirt=705")
                val _ = awaitChannel(705)
                assertEquals(listOf(lockedShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })

                // 4. @remattach=force detaches unlocked #RLV body attachment under @sharedunwear=n.
                grid.sendOwnerSay(collarId, "Collar", "@attach:Outfits/Formal=force,getinvworn:Outfits=706")
                val _ = awaitChannel(706)
                assertTrue(formalBraceletId in session.wornItemIdsSnapshot())
                session.attachmentStateReconciler.recordAttach(
                    itemIds = setOf(formalBraceletId),
                    attachmentPt = 6, // Right Hand
                    replacedIds = emptySet(),
                    optimisticCofAddItemId = null,
                    recordReplacedOptimisticCofRemoval = false,
                )
                grid.sendOwnerSay(collarId, "Collar", "@remattach=force,getinvworn:Outfits=707")
                val _ = awaitChannel(707)
                assertFalse(formalBraceletId in session.wornItemIdsSnapshot())

                // 5. @detachme=force from formalBraceletId succeeds even when collarId holds @sharedunwear=n.
                grid.sendOwnerSay(collarId, "Collar", "@attach:Outfits/Formal=force,getinvworn:Outfits=708")
                val _ = awaitChannel(708)
                assertTrue(formalBraceletId in session.wornItemIdsSnapshot())
                grid.sendOwnerSay(formalBraceletId, "Formal Bracelet", "@detachme=force,getinvworn:Outfits=709")
                val _ = awaitChannel(709)
                assertFalse("Expected @detachme=force to succeed under @sharedunwear=n held by collar", formalBraceletId in session.wornItemIdsSnapshot())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }
}
