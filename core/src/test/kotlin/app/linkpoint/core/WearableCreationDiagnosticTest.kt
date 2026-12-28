package app.linkpoint.core

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class WearableCreationDiagnosticTest {
    @Test
    fun distinguishesExactNewWearableFromDecoysAndMissingItem() {
        val root = UUID(1, 2)
        val owner = UUID(3, 4)
        val other = UUID(5, 6)
        val name = "Expected Pants"
        val before = InventoryState(rootId = root)
        fun item(id: Long, itemOwner: UUID = owner, flags: Int = WearableType.PANTS.code) = InventoryItem(
            id = UUID(0, id),
            parentId = root,
            name = name,
            assetType = 5,
            invType = 18,
            description = "",
            assetId = null,
            flags = flags,
            ownerId = itemOwner,
        )
        val decoys = listOf(item(1, other), item(2, flags = WearableType.SHIRT.code))
        fun describe(items: List<InventoryItem>) = WearableCreationDiagnostic.describe(
            before,
            before.copy(items = mapOf(root to items), loaded = setOf(root)),
            owner,
            WearableType.PANTS,
            name,
            capsSettled = true,
            fetchCapPresent = false,
        )
        val missing = describe(decoys)
        assertTrue(missing.contains("nameMatches=2, exactMatches=0"))
        val exact = describe(decoys + item(3))
        assertTrue(exact.contains("nameMatches=3, exactMatches=1"))
        assertTrue(exact.contains("loadedBefore=false, loadedAfter=true"))
        assertFalse(exact.contains(name))
        assertFalse(exact.contains(root.toString()))
        assertFalse(exact.contains(owner.toString()))
    }
}
