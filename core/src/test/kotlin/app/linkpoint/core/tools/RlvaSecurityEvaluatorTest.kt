package app.linkpoint.core.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RlvaSecurityEvaluatorTest {

    private fun enabledEngine(): RlvaEngine = RlvaEngine(enabled = true)

    @Test
    fun allRlva242SecurityDirectionalAndControlCommandsAreSupportedWithoutUnsupportedAudit() {
        val rlva = enabledEngine()
        val obj = UUID.randomUUID()
        val target = UUID.randomUUID()

        val commands = listOf(
            "@permissive=n",
            "@recvchat_sec=n",
            "@recvchatfrom:$target=n",
            "@recvemote_sec=n",
            "@recvemotefrom:$target=n",
            "@sendim_sec=n",
            "@sendimto:$target=n",
            "@recvim_sec=n",
            "@recvimfrom:$target=n",
            "@startim=n",
            "@startim_sec=n",
            "@startimto:$target=n",
            "@sendchannel_sec=n",
            "@tplure_sec=n",
            "@accepttp_sec=n",
            "@tprequest=n",
            "@tprequest_sec=n",
            "@accepttprequest=n",
            "@accepttprequest_sec=n",
            "@share_sec=n",
            "@setgroup=n",
            "@shownearby=n",
            "@shownames_sec=n",
            "@shownametags_sec=n",
            "@touchhud_sec=n",
            "@touchworld_sec=n",
            "@touchattach_sec=n",
            "@touchattachself_sec=n",
            "@touchattachother_sec=n",
            "@touchall_sec=n",
            "@edit_sec=n",
            "@editworld_sec=n",
            "@editattach_sec=n",
        )

        for (cmd in commands) {
            val _ = rlva.processCommand(obj, "Collar", cmd)
        }

        val audit = rlva.auditLog()
        assertEquals(commands.size, audit.size)
        assertTrue(
            "Expected zero UNSUPPORTED audit entries, got: ${audit.filter { it.outcome == RlvaAuditOutcome.UNSUPPORTED }}",
            audit.none { it.outcome == RlvaAuditOutcome.UNSUPPORTED },
        )
        assertTrue(audit.all { it.outcome == RlvaAuditOutcome.APPLIED })
    }

    @Test
    fun secRestrictionRequiresSameObjectExceptionAndRejectsCrossObjectException() {
        val rlva = enabledEngine()
        val objectA = UUID.randomUUID()
        val objectB = UUID.randomUUID()
        val senderX = UUID.randomUUID()
        val senderY = UUID.randomUUID()

        val _ = rlva.processCommand(objectA, "CollarA", "@recvchat_sec=n")
        val _ = rlva.processCommand(objectB, "RelayB", "@recvchat:$senderX=add")

        assertFalse("Cross-object exception must not bypass objectA's @recvchat_sec=n", rlva.canReceiveChat(senderX))
        assertFalse(rlva.canReceiveChat(senderY))

        val _ = rlva.processCommand(objectA, "CollarA", "@recvchat:$senderX=add")
        assertTrue("Same-object exception must satisfy objectA's @recvchat_sec=n", rlva.canReceiveChat(senderX))
        assertFalse(rlva.canReceiveChat(senderY))

        // If objectB also adds @recvchat_sec=n, both objects must grant the exception.
        val _ = rlva.processCommand(objectB, "RelayB", "@recvchat_sec=n")
        assertTrue("Both objectA and objectB hold recvchat:$senderX=add", rlva.canReceiveChat(senderX))

        val _ = rlva.processCommand(objectB, "RelayB", "@recvchat:$senderX=rem")
        assertFalse("Removing objectB's exception must re-block under objectB's @recvchat_sec=n", rlva.canReceiveChat(senderX))
    }

    @Test
    fun permissiveEnforcesPerObjectScopingAcrossPlainRestrictionsAndRestoresGlobalOnRelease() {
        val rlva = enabledEngine()
        val objectA = UUID.randomUUID()
        val objectB = UUID.randomUUID()
        val objectC = UUID.randomUUID()
        val target = UUID.randomUUID()

        // Plain @sendim=n on objectA + exception on objectB works globally when @permissive=n is inactive.
        val _ = rlva.processCommand(objectA, "CollarA", "@sendim=n,tplure=n,edit=n,sendchannel=n")
        val _ = rlva.processCommand(objectB, "RelayB", "@sendim:$target=add,tplure:$target=add,edit:$target=add,sendchannel:42=add")

        assertTrue(rlva.canSendIm(target))
        assertTrue(rlva.canAcceptTeleportLure(target))
        assertTrue(rlva.canEditObject(target))
        assertTrue(rlva.canSendChannel(42))

        // Activating @permissive=n on objectC switches all plain restrictions to per-object scoping.
        val _ = rlva.processCommand(objectC, "LockC", "@permissive=n")
        assertFalse(rlva.canSendIm(target))
        assertFalse(rlva.canAcceptTeleportLure(target))
        assertFalse(rlva.canEditObject(target))
        assertFalse(rlva.canSendChannel(42))

        // Adding exception on objectA itself satisfies objectA's lock even while @permissive=n is active.
        val _ = rlva.processCommand(objectA, "CollarA", "@sendim:$target=add")
        assertTrue(rlva.canSendIm(target))
        assertFalse(rlva.canAcceptTeleportLure(target))

        // Releasing @permissive=y restores global exception scoping.
        val _ = rlva.processCommand(objectC, "LockC", "@permissive=y")
        assertTrue(rlva.canSendIm(target))
        assertTrue(rlva.canAcceptTeleportLure(target))
        assertTrue(rlva.canEditObject(target))
        assertTrue(rlva.canSendChannel(42))
    }

    @Test
    fun directionalDenialsAlwaysBlockMatchingUuidEvenWhenExceptionsExist() {
        val rlva = enabledEngine()
        val collar = UUID.randomUUID()
        val target = UUID.randomUUID()
        val other = UUID.randomUUID()

        val _ = rlva.processCommand(
            collar,
            "Collar",
            "@recvchat:$target=add,recvchatfrom:$target=n," +
                "recvemote:$target=add,recvemotefrom:$target=n," +
                "sendim:$target=add,sendimto:$target=n," +
                "recvim:$target=add,recvimfrom:$target=n," +
                "startim:$target=add,startimto:$target=n",
        )

        assertFalse(rlva.canReceiveChat(target))
        assertTrue(rlva.canReceiveChat(other))

        assertFalse(rlva.canReceiveEmote(target))
        assertTrue(rlva.canReceiveEmote(other))

        assertFalse(rlva.canSendIm(target))
        assertTrue(rlva.canSendIm(other))

        assertFalse(rlva.canReceiveIm(target))
        assertTrue(rlva.canReceiveIm(other))

        assertFalse(rlva.canStartIm(target))
        assertTrue(rlva.canStartIm(other))
    }

    @Test
    fun autoAcceptTeleportAndTeleportRequestHonorSecScoping() {
        val rlva = enabledEngine()
        val collar = UUID.randomUUID()
        val otherObj = UUID.randomUUID()
        val owner = UUID.randomUUID()
        val stranger = UUID.randomUUID()

        // Cross-object @accepttprequest:owner=add cannot bypass collar's @tprequest_sec=n.
        val _ = rlva.processCommand(collar, "Collar", "@tprequest_sec=n")
        val _ = rlva.processCommand(otherObj, "Other", "@accepttprequest:$owner=add")
        assertFalse(rlva.shouldAutoAcceptTeleportRequest(owner))
        assertFalse(rlva.canAcceptTeleportRequest(owner))

        // Same-object @accepttprequest:owner=add satisfies collar's @tprequest_sec=n.
        val _ = rlva.processCommand(collar, "Collar", "@accepttprequest:$owner=add")
        assertTrue(rlva.shouldAutoAcceptTeleportRequest(owner))
        assertTrue(rlva.canAcceptTeleportRequest(owner))
        assertFalse(rlva.shouldAutoAcceptTeleportRequest(stranger))
        assertFalse(rlva.canAcceptTeleportRequest(stranger))

        // @accepttprequest_sec=n requires the holding object to grant @accepttprequest:<uuid>=add.
        rlva.clearAll()
        val _ = rlva.processCommand(collar, "Collar", "@accepttprequest_sec=n")
        val _ = rlva.processCommand(otherObj, "Other", "@accepttprequest:$owner=add")
        assertFalse(rlva.shouldAutoAcceptTeleportRequest(owner))
        val _ = rlva.processCommand(collar, "Collar", "@accepttprequest:$owner=add")
        assertTrue(rlva.shouldAutoAcceptTeleportRequest(owner))
    }

    @Test
    fun getStatusPreservesOriginalCommandKeysAndClearReleaseAreAtomic() {
        val rlva = enabledEngine()
        val objectA = UUID.randomUUID()
        val objectB = UUID.randomUUID()
        val target = UUID.randomUUID()

        val _ = rlva.processCommand(
            objectA,
            "CollarA",
            "@recvchat_sec=n,permissive=n,recvchatfrom:$target=n,startimto:$target=n,setgroup=n,shownearby=n",
        )
        val _ = rlva.processCommand(objectB, "RelayB", "@sendim_sec=n,tprequest_sec=n")

        val statusA = (rlva.processCommand(objectA, "CollarA", "@getstatus=1001").single() as RlvaEffect.ReplyOnChannel).message
        assertTrue(statusA.contains("recvchat_sec"))
        assertTrue(statusA.contains("permissive"))
        assertTrue(statusA.contains("recvchatfrom:$target"))
        assertTrue(statusA.contains("startimto:$target"))
        assertTrue(statusA.contains("setgroup"))
        assertTrue(statusA.contains("shownearby"))

        val statusAll = (rlva.processCommand(objectA, "CollarA", "@getstatusall=1002").single() as RlvaEffect.ReplyOnChannel).message
        assertTrue(statusAll.contains("recvchat_sec"))
        assertTrue(statusAll.contains("sendim_sec"))
        assertTrue(statusAll.contains("tprequest_sec"))

        // @clear on objectA removes all objectA locks while leaving objectB intact.
        val _ = rlva.processCommand(objectA, "CollarA", "@clear")
        assertTrue(rlva.canSetGroup())
        assertTrue(rlva.canShowNearby())
        assertTrue(rlva.canReceiveChat(target))
        assertFalse(rlva.canSendIm(target))
        assertFalse(rlva.canAcceptTeleportRequest(target))

        // releaseObject on objectB removes all remaining locks.
        rlva.releaseObject(objectB)
        assertTrue(rlva.canSendIm(target))
        assertTrue(rlva.canAcceptTeleportRequest(target))
        assertEquals(0, rlva.activeCount)
    }

    @Test
    fun disabledRlvaEngineAlwaysReturnsOpenForAllNewGates() {
        val rlva = RlvaEngine(enabled = false)
        val obj = UUID.randomUUID()
        val target = UUID.randomUUID()

        // Even if restrictions exist while enabled, disabling immediately opens all gates.
        rlva.enabled = true
        val _ = rlva.processCommand(
            obj,
            "Collar",
            "@permissive=n,recvchat_sec=n,sendim_sec=n,startim_sec=n,setgroup=n,shownearby=n,tprequest_sec=n,accepttprequest=n",
        )
        rlva.enabled = false

        assertTrue(rlva.canReceiveChat(target))
        assertTrue(rlva.canSendIm(target))
        assertTrue(rlva.canStartIm(target))
        assertTrue(rlva.canSetGroup())
        assertTrue(rlva.canShowNearby())
        assertTrue(rlva.canAcceptTeleportRequest(target))
        assertFalse(rlva.shouldAutoAcceptTeleportRequest(target))
        assertTrue(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(target)))
        assertTrue(rlva.canEditTarget(RlvaEngine.EditScope.ATTACHMENT, listOf(target)))
    }

    @Test
    fun canEditTargetEnforcesEditSecPermissiveSplitTargetsAndEditObj() {
        val rlva = enabledEngine()
        val controllerA = UUID.randomUUID()
        val controllerB = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val childId = UUID.randomUUID()

        val _ = rlva.processCommand(controllerA, "CollarA", "@edit_sec=n,edit:$rootId=add")
        val _ = rlva.processCommand(controllerB, "CollarB", "@edit_sec=n,edit:$childId=add")

        assertFalse(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(rootId)))
        assertFalse(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(childId)))
        assertTrue(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(childId, rootId)))
        assertTrue(rlva.canEditTarget(RlvaEngine.EditScope.ATTACHMENT, listOf(childId, rootId)))

        // @editattach_sec=n on a controller without an exception restricts ATTACHMENT scope while leaving WORLD scope open.
        val controllerC = UUID.randomUUID()
        val _ = rlva.processCommand(controllerC, "CollarC", "@editattach_sec=n")
        assertTrue(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(childId, rootId)))
        assertFalse(rlva.canEditTarget(RlvaEngine.EditScope.ATTACHMENT, listOf(childId, rootId)))

        // @editobj:<uuid>=n overrides any matching candidate UUID.
        val _ = rlva.processCommand(controllerB, "CollarB", "@editobj:$rootId=n")
        assertFalse(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(childId, rootId)))
    }

    @Test
    fun canEditTargetEvaluatesScopeSecPermissiveSplitUuidsAndEditObj() {
        val rlva = enabledEngine()
        val controllerA = UUID.randomUUID()
        val controllerB = UUID.randomUUID()
        val controllerC = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val childId = UUID.randomUUID()

        val _ = rlva.processCommand(controllerA, "CollarA", "@edit_sec=n,edit:$rootId=add")
        val _ = rlva.processCommand(controllerB, "CollarB", "@edit_sec=n,edit:$childId=add")

        assertFalse(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(rootId)))
        assertFalse(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(childId)))
        assertTrue(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(childId, rootId)))

        // Scope isolation: @editworld + @permissive on Controller C blocks WORLD while leaving ATTACHMENT allowed.
        val _ = rlva.processCommand(controllerC, "CollarC", "@editworld=n,permissive=n")
        val _ = rlva.processCommand(controllerB, "CollarB", "@editworld:$childId=add")
        assertFalse(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(childId, rootId)))
        assertTrue(rlva.canEditTarget(RlvaEngine.EditScope.ATTACHMENT, listOf(childId, rootId)))

        val _ = rlva.processCommand(controllerC, "CollarC", "@editworld:$rootId=add")
        assertTrue(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(childId, rootId)))

        // @editobj on any candidate UUID denies the target.
        val _ = rlva.processCommand(controllerB, "CollarB", "@editobj:$rootId=n")
        assertFalse(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(childId, rootId)))
        assertFalse(rlva.canEditTarget(RlvaEngine.EditScope.ATTACHMENT, listOf(childId, rootId)))

        // Disabled engine opens canEditTarget immediately.
        rlva.enabled = false
        assertTrue(rlva.canEditTarget(RlvaEngine.EditScope.WORLD, listOf(childId, rootId)))
    }

    @Test
    fun canEditTargetUnifiesCrossScopeExceptionsAndEnforcesEditWorldSecAndEditAttachSec() {
        val rlva = enabledEngine()
        val controllerA = UUID.randomUUID()
        val controllerB = UUID.randomUUID()
        val propId = UUID.randomUUID()
        val hudId = UUID.randomUUID()
        val collarId = UUID.randomUUID()
        val otherId = UUID.randomUUID()

        assertTrue("editworld_sec" in SUPPORTED_RESTRICTION_BEHAVIOURS)
        assertTrue("editattach_sec" in SUPPORTED_RESTRICTION_BEHAVIOURS)
        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, classifyRlvaCommandBehaviour("editworld_sec"))
        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, classifyRlvaCommandBehaviour("editattach_sec"))

        // 1. @edit:<uuid>=add satisfies @editworld=n and @editattach=n in a single composite pass.
        val _ = rlva.processCommand(controllerA, "CollarA", "@editworld=n,editattach=n")
        val _ = rlva.processCommand(controllerB, "RelayB", "@edit:$propId=add,edit:$hudId=add")
        assertTrue(rlva.canEditWorld(propId))
        assertFalse(rlva.canEditWorld(otherId))
        assertTrue(rlva.canEditAttach(hudId))
        assertFalse(rlva.canEditAttach(otherId))

        // 2. Scoped exceptions satisfy global @edit=n only within their own scope (not unscoped or opposite scope).
        val _ = rlva.processCommand(controllerA, "CollarA", "@clear,edit=n")
        val _ = rlva.processCommand(controllerB, "RelayB", "@clear,editworld:$propId=add,editattach:$collarId=add")
        assertTrue(rlva.canEditWorld(propId))
        assertFalse(rlva.canEditAttach(propId))
        assertFalse(rlva.canEditObject(propId))
        assertTrue(rlva.canEditAttach(collarId))
        assertFalse(rlva.canEditWorld(collarId))
        assertFalse(rlva.canEditObject(collarId))
        assertFalse(rlva.canEdit())

        // 3. @editattach_sec=n enforces per-object exception ownership for both @edit and @editattach exceptions.
        val _ = rlva.processCommand(controllerA, "CollarA", "@clear,editattach_sec=n,editattach:$collarId=add")
        val _ = rlva.processCommand(controllerB, "RelayB", "@clear,edit:$hudId=add")
        assertFalse(rlva.canEditAttach(hudId))
        assertTrue(rlva.canEditAttach(collarId))
        assertTrue(rlva.canEditWorld(hudId))
        val _ = rlva.processCommand(controllerA, "CollarA", "@edit:$hudId=add")
        assertTrue(rlva.canEditAttach(hudId))

        // 4. @editworld_sec=n enforces per-object exception ownership for both @edit and @editworld exceptions.
        val _ = rlva.processCommand(controllerA, "CollarA", "@clear,editworld_sec=n")
        val _ = rlva.processCommand(controllerB, "RelayB", "@clear,edit:$propId=add,editworld:$propId=add")
        assertFalse(rlva.canEditWorld(propId))
        assertTrue(rlva.canEditAttach(propId))
        val _ = rlva.processCommand(controllerA, "CollarA", "@edit:$propId=add")
        assertTrue(rlva.canEditWorld(propId))

        // 5. @permissive=n enforces per-object exception ownership for plain @editworld=n / @editattach=n.
        val _ = rlva.processCommand(controllerA, "CollarA", "@clear,permissive=n,editworld=n")
        val _ = rlva.processCommand(controllerB, "RelayB", "@clear,edit:$propId=add")
        assertFalse(rlva.canEditWorld(propId))
        val _ = rlva.processCommand(controllerA, "CollarA", "@edit:$propId=add")
        assertTrue(rlva.canEditWorld(propId))

        // 6. @editobj:<uuid>=n and @interact=n always override edit exceptions.
        val _ = rlva.processCommand(controllerB, "DenierB", "@editobj:$propId=n")
        assertFalse(rlva.canEditWorld(propId))
        val _ = rlva.processCommand(controllerB, "DenierB", "@clear,interact=n")
        assertFalse(rlva.canEditWorld(propId))
    }

    @Test
    fun groupImChecksMatchUuidCaseInsensitiveNameAndAllGroupsForExceptionsAndDenials() {
        val rlva = enabledEngine()
        val collar = UUID.randomUUID()
        val buildersId = UUID.randomUUID()
        val rpId = UUID.randomUUID()
        val peerId = UUID.randomUUID()

        // 1. @sendim=n with @sendim:allgroups=add allows formal groups only (not 1:1 or conference).
        val _ = rlva.processCommand(collar, "Collar", "@sendim=n,sendim:allgroups=add")
        assertTrue(rlva.canSendIm(buildersId, isGroup = true, groupName = "Builders Brewery"))
        assertTrue(rlva.canSendIm(rpId, isGroup = true, groupName = "Roleplay Guild"))
        assertFalse("allgroups must never match 1:1 IMs", rlva.canSendIm(peerId))
        assertFalse("allgroups must never match conferences (isGroup=false)", rlva.canSendIm(buildersId, isGroup = false, groupName = "Builders Brewery"))

        // 2. Case-insensitive group name exception matches only the named group.
        rlva.clearAll()
        val _ = rlva.processCommand(collar, "Collar", "@recvim=n,recvim:Builders Brewery=add")
        assertTrue(rlva.canReceiveIm(buildersId, isGroup = true, groupName = "builders brewery"))
        assertTrue(rlva.canReceiveIm(buildersId, isGroup = true, groupName = "  BUILDERS BREWERY  "))
        assertFalse(rlva.canReceiveIm(rpId, isGroup = true, groupName = "Roleplay Guild"))
        assertFalse(rlva.canReceiveIm(buildersId, isGroup = false, groupName = "Builders Brewery"))

        // 3. @startim=n with @startim:allgroups=add allows starting group sessions only.
        rlva.clearAll()
        val _ = rlva.processCommand(collar, "Collar", "@startim=n,startim:allgroups=add")
        assertTrue(rlva.canStartIm(buildersId, isGroup = true, groupName = "Builders Brewery"))
        assertFalse(rlva.canStartIm(peerId))
        assertFalse(rlva.canStartIm(buildersId, isGroup = false, groupName = "Builders Brewery"))

        // 4. Directional group denials block matching groups even when global IM locks are off.
        rlva.clearAll()
        val _ = rlva.processCommand(collar, "Collar", "@sendimto:allgroups=n,recvimfrom:Roleplay Guild=n,startimto:allgroups=n")
        assertFalse(rlva.canSendIm(buildersId, isGroup = true, groupName = "Builders Brewery"))
        assertTrue("sendimto:allgroups=n must not block 1:1 IM", rlva.canSendIm(peerId))
        assertTrue("sendimto:allgroups=n must not block conference", rlva.canSendIm(buildersId, isGroup = false, groupName = "Builders Brewery"))

        assertFalse(rlva.canReceiveIm(rpId, isGroup = true, groupName = "roleplay guild"))
        assertTrue(rlva.canReceiveIm(buildersId, isGroup = true, groupName = "Builders Brewery"))
        assertTrue(rlva.canReceiveIm(peerId))

        assertFalse(rlva.canStartIm(buildersId, isGroup = true, groupName = "Builders Brewery"))
        assertTrue(rlva.canStartIm(peerId))
        assertTrue(rlva.canStartIm(buildersId, isGroup = false, groupName = "Builders Brewery"))

        // 5. Directional denial overrides matching group exception.
        rlva.clearAll()
        val _ = rlva.processCommand(collar, "Collar", "@sendim=n,sendim:allgroups=add,sendimto:Roleplay Guild=n")
        assertTrue(rlva.canSendIm(buildersId, isGroup = true, groupName = "Builders Brewery"))
        assertFalse(rlva.canSendIm(rpId, isGroup = true, groupName = "Roleplay Guild"))
    }

    @Test
    fun groupImChecksEnforcePerObjectSecAndPermissiveScoping() {
        val rlva = enabledEngine()
        val objectA = UUID.randomUUID()
        val objectB = UUID.randomUUID()
        val objectC = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        // @sendim_sec=n on objectA rejects cross-object @sendim:allgroups=add on objectB.
        val _ = rlva.processCommand(objectA, "CollarA", "@sendim_sec=n")
        val _ = rlva.processCommand(objectB, "RelayB", "@sendim:allgroups=add")
        assertFalse(rlva.canSendIm(groupId, isGroup = true, groupName = "Builders Brewery"))

        // Same-object group-name exception on objectA satisfies objectA's @sendim_sec=n.
        val _ = rlva.processCommand(objectA, "CollarA", "@sendim:Builders Brewery=add")
        assertTrue(rlva.canSendIm(groupId, isGroup = true, groupName = "Builders Brewery"))
        assertFalse(rlva.canSendIm(UUID.randomUUID(), isGroup = true, groupName = "Other Group"))

        // @permissive=n enforces per-object exception ownership for plain @recvim=n.
        rlva.clearAll()
        val _ = rlva.processCommand(objectA, "CollarA", "@recvim=n")
        val _ = rlva.processCommand(objectB, "RelayB", "@recvim:allgroups=add")
        assertTrue(rlva.canReceiveIm(groupId, isGroup = true, groupName = "Builders Brewery"))

        val _ = rlva.processCommand(objectC, "LockC", "@permissive=n")
        assertFalse(rlva.canReceiveIm(groupId, isGroup = true, groupName = "Builders Brewery"))

        val _ = rlva.processCommand(objectA, "CollarA", "@recvim:allgroups=add")
        assertTrue(rlva.canReceiveIm(groupId, isGroup = true, groupName = "Builders Brewery"))

        // Safety override: disabling RLVa bypasses group IM restrictions immediately.
        rlva.enabled = false
        assertTrue(rlva.canSendIm(groupId, isGroup = true, groupName = "Builders Brewery"))
        assertTrue(rlva.canReceiveIm(groupId, isGroup = true, groupName = "Builders Brewery"))
        assertTrue(rlva.canStartIm(groupId, isGroup = true, groupName = "Builders Brewery"))
    }

    @Test
    fun showNamesSecAndShowNametagsSecEnforcePerObjectExceptionOwnershipAndPermissiveScoping() {
        val rlva = enabledEngine()
        val collarA = UUID.randomUUID()
        val relayB = UUID.randomUUID()
        val lockC = UUID.randomUUID()
        val partner = UUID.randomUUID()
        val stranger = UUID.randomUUID()

        assertTrue("shownames_sec" in SUPPORTED_RESTRICTION_BEHAVIOURS)
        assertTrue("shownametags_sec" in SUPPORTED_RESTRICTION_BEHAVIOURS)

        // 1. Cross-object @shownames:<uuid>=add cannot bypass collarA's @shownames_sec=n.
        val _ = rlva.processCommand(collarA, "CollarA", "@shownames_sec=n")
        val _ = rlva.processCommand(relayB, "RelayB", "@shownames:$partner=add")
        assertFalse("Cross-object exception must not bypass @shownames_sec=n", rlva.canShowNames(partner))
        assertFalse("Cross-object exception must not bypass nametags under @shownames_sec=n", rlva.canShowNametags(partner))

        // Verify exception is stored as an exception entry in activeRestrictions().
        val exceptionEntry = rlva.activeRestrictions().firstOrNull {
            it.objectId == relayB && it.behaviour == "shownames" && it.option == partner.toString()
        }
        assertTrue("shownames:<uuid>=add must be stored in exceptionsByObject", exceptionEntry?.isException == true)

        // Same-object exception satisfies collarA's @shownames_sec=n for partner only.
        val _ = rlva.processCommand(collarA, "CollarA", "@shownames:$partner=add")
        assertTrue(rlva.canShowNames(partner))
        assertTrue(rlva.canShowNametags(partner))
        assertFalse(rlva.canShowNames(stranger))
        assertFalse(rlva.canShowNametags(stranger))

        // 2. Conflicting second secure lock without exception re-hides partner.
        val _ = rlva.processCommand(lockC, "LockC", "@shownames_sec=n")
        assertFalse("Every @shownames_sec holder must grant the exception", rlva.canShowNames(partner))
        assertFalse(rlva.canShowNametags(partner))
        val _ = rlva.processCommand(lockC, "LockC", "@clear")
        assertTrue(rlva.canShowNames(partner))

        // 3. @shownametags_sec=n enforces per-object ownership for both shownametags and shownames exceptions.
        val _ = rlva.processCommand(collarA, "CollarA", "@clear,shownametags_sec=n")
        val _ = rlva.processCommand(relayB, "RelayB", "@clear,shownametags:$partner=add,shownames:$partner=add")
        assertFalse(rlva.canShowNametags(partner))
        assertTrue(rlva.canShowNames(partner))
        val _ = rlva.processCommand(collarA, "CollarA", "@shownametags:$partner=add")
        assertTrue(rlva.canShowNametags(partner))
        assertFalse(rlva.canShowNametags(stranger))

        // 4. @permissive=n enforces per-object scoping on plain @shownames=n and @shownametags=n.
        val _ = rlva.processCommand(collarA, "CollarA", "@clear,shownames=n")
        val _ = rlva.processCommand(relayB, "RelayB", "@clear,shownames:$partner=add")
        assertTrue("Without @permissive=n, cross-object exception satisfies plain @shownames=n", rlva.canShowNames(partner))
        val _ = rlva.processCommand(lockC, "LockC", "@permissive=n")
        assertFalse("Under @permissive=n, cross-object exception must not bypass plain @shownames=n", rlva.canShowNames(partner))
        assertFalse(rlva.canShowNametags(partner))
        val _ = rlva.processCommand(collarA, "CollarA", "@shownames:$partner=add")
        assertTrue(rlva.canShowNames(partner))
        assertTrue(rlva.canShowNametags(partner))

        // 5. Disabling RLVa immediately opens all name and nametag gates.
        rlva.enabled = false
        assertTrue(rlva.canShowNames(stranger))
        assertTrue(rlva.canShowNametags(stranger))
    }
}
