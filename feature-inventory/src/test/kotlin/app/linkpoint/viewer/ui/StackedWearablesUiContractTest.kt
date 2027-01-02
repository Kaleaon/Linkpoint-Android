package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StackedWearablesUiContractTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun outfitsAppearanceScreenFlattensStackedWearablesAndUsesPerItemTakeOff() {
        val src = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" + loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "OutfitsAndWornTab must flatten per-slot wearable lists sorted by WearableType.code",
            src.contains("wornWearables.entries") && src.contains(".flatMap { it.value }"),
        )
        assertTrue(
            "OutfitsAndWornTab must call takeOffWearableItemResult(worn.itemId) for per-layer removal",
            src.contains("host.session.takeOffWearableItemResult(worn.itemId)"),
        )
        assertFalse(
            "OutfitsAppearanceScreen should no longer call whole-slot takeOffWearable from per-item rows",
            src.contains("host.session.takeOffWearable("),
        )
    }

    @Test
    fun bomWearablesStatusCardIteratesAllStackedLayersPerSlot() {
        val src = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "BomWearablesStatusCard must iterate every layer in each slot of liveWearables",
            src.contains("for ((slot, layers) in liveWearables.entries.sortedBy { it.key.code })") &&
                src.contains("for (worn in layers)"),
        )
    }

    @Test
    fun inventoryActionBottomSheetExposesDistinctAddAndReplaceActions() {
        val src = loadPackage("app", "app.linkpoint.viewer.ui") + loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "InventoryActionBottomSheet must gate Add Layer on allowsMultipleLayers",
            src.contains("wt != null && wt.allowsMultipleLayers"),
        )
        assertTrue(
            "InventoryActionBottomSheet must pass replace = false for Add Layer and replace = true for Wear (Replace)",
            src.contains("itemActionController.wearItem(item, replace = false") &&
                src.contains("itemActionController.wearItem(item, replace = true"),
        )
        assertTrue(
            "InventoryActionBottomSheet must call takeOffWearableItemResult(wornEntry.itemId) for per-item removal",
            src.contains("host.session.takeOffWearableItemResult(wornEntry.itemId)"),
        )
    }
}
