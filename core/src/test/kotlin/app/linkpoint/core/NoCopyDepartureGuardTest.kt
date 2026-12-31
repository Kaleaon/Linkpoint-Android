package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.WornItemBlockedAction
import app.linkpoint.core.tools.RlvaEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class NoCopyDepartureGuardTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID(0L, 1L)
    private val objectsId = UUID(0L, 2L)
    private val protectedVaultId = UUID(0L, 3L)
    private val protectedChildId = UUID(0L, 4L)
    private val rlvRootId = UUID(0L, 10L)
    private val lockedRlvId = UUID(0L, 11L)
    private val unlockedRlvId = UUID(0L, 12L)
    private val externalTargetId = UUID(0L, 13L)

    private fun sampleItem(
        id: UUID = UUID.randomUUID(),
        parentId: UUID = objectsId,
        name: String = "Relic",
        assetType: Int = 6,
        invType: Int = 6,
        assetId: UUID? = UUID.randomUUID(),
        ownerMask: Long = InventoryItem.PERM_TRANSFER,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = invType,
        description = "",
        assetId = assetId,
        ownerMask = ownerMask,
    )

    private fun buildFixture(
        items: Map<UUID, List<InventoryItem>>,
        protectedFolderIds: Set<UUID> = setOf(protectedVaultId),
    ): Pair<InventoryState, InventoryRlvaGuard> {
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                protectedVaultId to InventoryFolder(protectedVaultId, rootId, "Vault", -1, 1),
                protectedChildId to InventoryFolder(protectedChildId, protectedVaultId, "Rare", -1, 1),
                rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                lockedRlvId to InventoryFolder(lockedRlvId, rlvRootId, "Locked", -1, 1),
                unlockedRlvId to InventoryFolder(unlockedRlvId, rlvRootId, "Unlocked", -1, 1),
                externalTargetId to InventoryFolder(externalTargetId, rootId, "ExternalTarget", -1, 1),
            ),
            items = items,
            loaded = setOf(
                rootId,
                objectsId,
                protectedVaultId,
                protectedChildId,
                rlvRootId,
                lockedRlvId,
                unlockedRlvId,
                externalTargetId,
            ),
            userProtectedFolderIds = protectedFolderIds,
        )
        val rlva = RlvaEngine(enabled = true)
        val _ = rlva.processCommand(UUID.randomUUID(), "Collar", "@detach:Locked=n,detach:LinkedLocked=n")
        return inv to InventoryRlvaGuard(rlva)
    }

    @Test
    fun evaluateNoCopyDepartureGuardEnforcesAllThreeGuardsAcrossShareAddToObjectAndRez() {
        val protectedNoCopy = sampleItem(id = UUID(1L, 1L), parentId = protectedChildId, name = "Vault Relic")
        val wornNoCopy = sampleItem(id = UUID(1L, 2L), parentId = objectsId, name = "Worn HUD")
        val rlvLockedNoCopy = sampleItem(id = UUID(1L, 3L), parentId = lockedRlvId, name = "Locked Collar")
        val symlinkedNoCopy = sampleItem(id = UUID(1L, 4L), parentId = externalTargetId, name = "Symlinked Lock")
        val folderSymlink = sampleItem(
            id = UUID(1L, 5L),
            parentId = rlvRootId,
            name = "LinkedLocked",
            assetType = AT_LINK_FOLDER,
            invType = 0,
            assetId = externalTargetId,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val unlockedNoCopy = sampleItem(id = UUID(1L, 6L), parentId = unlockedRlvId, name = "Unlocked Crate")

        val (inv, guard) = buildFixture(
            items = mapOf(
                protectedChildId to listOf(protectedNoCopy),
                objectsId to listOf(wornNoCopy),
                lockedRlvId to listOf(rlvLockedNoCopy),
                unlockedRlvId to listOf(unlockedNoCopy),
                externalTargetId to listOf(symlinkedNoCopy),
                rlvRootId to listOf(folderSymlink),
            ),
        )
        val wornIds = setOf(wornNoCopy.id)

        for (action in NoCopyDepartureAction.entries) {
            // 1. User-protected folder blocks
            val protectedDecision = evaluateNoCopyDepartureGuard(
                resolved = protectedNoCopy,
                action = action,
                inventory = inv,
                activeWornItemIds = wornIds,
                rlvaGuard = guard,
            )
            val protectedBlocked = protectedDecision as NoCopyDepartureDecision.Blocked.ProtectedFolder
            assertEquals(
                SessionNoticeReason.ItemInsideProtectedFolder("Vault Relic", "Vault"),
                protectedBlocked.typedReason,
            )
            assertTrue(protectedBlocked.reason.contains(action.protectedFolderActionDescription))

            // 2. Actively worn item blocks with action-specific SessionNoticeReason
            val wornDecision = evaluateNoCopyDepartureGuard(
                resolved = wornNoCopy,
                action = action,
                inventory = inv,
                activeWornItemIds = wornIds,
                rlvaGuard = guard,
            )
            val wornBlocked = wornDecision as NoCopyDepartureDecision.Blocked.ActivelyWorn
            val expectedWornReason = when (action) {
                NoCopyDepartureAction.SHARE -> SessionNoticeReason.WornItemCannotShare("Worn HUD")
                NoCopyDepartureAction.ADD_TO_OBJECT -> SessionNoticeReason.WornItemCannotAddToObject("Worn HUD")
                NoCopyDepartureAction.REZ -> SessionNoticeReason.WornItemCannotRez("Worn HUD")
            }
            assertEquals(expectedWornReason, wornBlocked.typedReason)

            // 3. Locked #RLV folder (direct and AT_LINK_FOLDER) blocks with RlvaInventoryRestricted
            val rlvDecision = evaluateNoCopyDepartureGuard(
                resolved = rlvLockedNoCopy,
                action = action,
                inventory = inv,
                activeWornItemIds = wornIds,
                rlvaGuard = guard,
            )
            val rlvBlocked = rlvDecision as NoCopyDepartureDecision.Blocked.RlvaLocked
            assertEquals(SessionNoticeReason.RlvaInventoryRestricted, rlvBlocked.typedReason)
            assertTrue(rlvBlocked.reason.contains(action.rlvaAction.verb))

            val symlinkDecision = evaluateNoCopyDepartureGuard(
                resolved = symlinkedNoCopy,
                action = action,
                inventory = inv,
                activeWornItemIds = wornIds,
                rlvaGuard = guard,
            )
            assertTrue(symlinkDecision is NoCopyDepartureDecision.Blocked.RlvaLocked)

            // 4. Unlocked no-copy item outside protected folders and not worn is allowed
            val allowedDecision = evaluateNoCopyDepartureGuard(
                resolved = unlockedNoCopy,
                action = action,
                inventory = inv,
                activeWornItemIds = wornIds,
                rlvaGuard = guard,
            )
            assertEquals(NoCopyDepartureDecision.Allowed, allowedDecision)
        }
    }

    @Test
    fun evaluateNoCopyDepartureGuardFollowsDeterministicCheckOrderAndAllowsCopyableItems() {
        val tripleGuardedNoCopy = sampleItem(
            id = UUID(2L, 1L),
            parentId = lockedRlvId,
            name = "Triple Guarded",
            ownerMask = InventoryItem.PERM_TRANSFER,
        )
        val tripleGuardedCopyable = sampleItem(
            id = UUID(2L, 2L),
            parentId = lockedRlvId,
            name = "Triple Guarded Copyable",
            ownerMask = InventoryItem.PERM_ALL,
        )
        val (invProtected, guard) = buildFixture(
            items = mapOf(lockedRlvId to listOf(tripleGuardedNoCopy, tripleGuardedCopyable)),
            protectedFolderIds = setOf(lockedRlvId),
        )
        val (invUnprotected, _) = buildFixture(
            items = mapOf(lockedRlvId to listOf(tripleGuardedNoCopy, tripleGuardedCopyable)),
            protectedFolderIds = emptySet(),
        )
        val wornIds = setOf(tripleGuardedNoCopy.id, tripleGuardedCopyable.id)

        for (action in NoCopyDepartureAction.entries) {
            // Protected folder takes precedence over actively worn and RLVa lock
            assertTrue(
                evaluateNoCopyDepartureGuard(
                    resolved = tripleGuardedNoCopy,
                    action = action,
                    inventory = invProtected,
                    activeWornItemIds = wornIds,
                    rlvaGuard = guard,
                ) is NoCopyDepartureDecision.Blocked.ProtectedFolder,
            )

            // Actively worn takes precedence over RLVa lock when folder is not user-protected
            assertTrue(
                evaluateNoCopyDepartureGuard(
                    resolved = tripleGuardedNoCopy,
                    action = action,
                    inventory = invUnprotected,
                    activeWornItemIds = wornIds,
                    rlvaGuard = guard,
                ) is NoCopyDepartureDecision.Blocked.ActivelyWorn,
            )

            // RLVa lock blocks when neither user-protected nor actively worn
            assertTrue(
                evaluateNoCopyDepartureGuard(
                    resolved = tripleGuardedNoCopy,
                    action = action,
                    inventory = invUnprotected,
                    activeWornItemIds = emptySet(),
                    rlvaGuard = guard,
                ) is NoCopyDepartureDecision.Blocked.RlvaLocked,
            )

            // Copyable item always short-circuits to Allowed even if protected, worn, and RLVa-locked
            assertEquals(
                NoCopyDepartureDecision.Allowed,
                evaluateNoCopyDepartureGuard(
                    resolved = tripleGuardedCopyable,
                    action = action,
                    inventory = invProtected,
                    activeWornItemIds = wornIds,
                    rlvaGuard = guard,
                ),
            )
        }
    }

    @Test
    fun canAddToObjectItemMatchesCanShareAndCanRezSemantics() {
        val lockedNoCopy = sampleItem(id = UUID(3L, 1L), parentId = lockedRlvId, name = "Locked NoCopy")
        val lockedCopyable = sampleItem(
            id = UUID(3L, 2L),
            parentId = lockedRlvId,
            name = "Locked Copyable",
            ownerMask = InventoryItem.PERM_ALL,
        )
        val (inv, guard) = buildFixture(
            items = mapOf(lockedRlvId to listOf(lockedNoCopy, lockedCopyable)),
        )

        val blocked = guard.canAddToObjectItem(inv, lockedNoCopy.id, lockedNoCopy) as InventoryRlvaGuard.Decision.Blocked
        assertEquals(SessionNoticeReason.RlvaInventoryRestricted, blocked.typedReason)
        assertTrue(blocked.reason.contains("added to an object"))
        assertTrue(guard.canAddToObjectItem(inv, lockedCopyable.id, lockedCopyable).isAllowed)
        assertTrue(guard.canAddToObjectItem(inv, UUID.randomUUID(), null).isAllowed)
    }

    @Test
    fun formatActivelyWornItemBlockedNoticeFormatsNamedAndGenericRezNotices() {
        val (namedText, namedReason) = formatActivelyWornItemBlockedNotice(
            item = sampleItem(name = "Amulet"),
            action = WornItemBlockedAction.REZ,
        )
        assertEquals(SessionNoticeReason.WornItemCannotRez("Amulet"), namedReason)
        assertTrue(namedText.contains("Amulet"))
        assertTrue(namedText.contains("rezzed"))

        val (genericText, genericReason) = formatActivelyWornItemBlockedNotice(
            item = null,
            action = WornItemBlockedAction.REZ,
        )
        assertEquals(SessionNoticeReason.WornItemCannotRez(null), genericReason)
        assertTrue(genericText.contains("rezzed"))
    }
}
