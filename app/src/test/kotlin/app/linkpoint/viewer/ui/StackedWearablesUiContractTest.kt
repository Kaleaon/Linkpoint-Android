package app.linkpoint.viewer.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StackedWearablesUiContractTest {

    private fun readAppSource(relativePath: String): String {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not find $relativePath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun outfitsAppearanceScreenFlattensStackedWearablesAndUsesPerItemTakeOff() {
        val src = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/OutfitsAppearanceScreen.kt")
        assertTrue(
            "OutfitsAndWornTab must flatten per-slot wearable lists sorted by WearableType.code",
            src.contains("wornWearables.entries") && src.contains(".flatMap { it.value }"),
        )
        assertTrue(
            "OutfitsAndWornTab must call takeOffWearableItem(worn.itemId) for per-layer removal",
            src.contains("host.session.takeOffWearableItem(worn.itemId)"),
        )
        assertTrue(
            "InventoryWearAndRezTab must call takeOffWearableItem(activeWornSlot.itemId)",
            src.contains("host.session.takeOffWearableItem(activeWornSlot.itemId)"),
        )
        assertTrue(
            "InventoryWearAndRezTab must expose Add (replace = false) and Replace (replace = true) for stackable wearables",
            src.contains("host.session.wearItem(item, replace = false)") &&
                src.contains("host.session.wearItem(item, replace = true)"),
        )
        assertFalse(
            "OutfitsAppearanceScreen should no longer call whole-slot takeOffWearable from per-item rows",
            src.contains("host.session.takeOffWearable("),
        )
    }

    @Test
    fun bomWearablesStatusCardIteratesAllStackedLayersPerSlot() {
        val src = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/OutfitBomDialogs.kt")
        assertTrue(
            "BomWearablesStatusCard must iterate every layer in each slot of liveWearables",
            src.contains("for ((slot, layers) in liveWearables.entries.sortedBy { it.key.code })") &&
                src.contains("for (worn in layers)"),
        )
    }

    @Test
    fun inventoryActionBottomSheetExposesDistinctAddAndReplaceActions() {
        val src = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/InfoScreens.kt")
        assertTrue(
            "InventoryActionBottomSheet must gate Add Layer on allowsMultipleLayers",
            src.contains("wt != null && wt.allowsMultipleLayers"),
        )
        assertTrue(
            "InventoryActionBottomSheet must pass replace = false for Add Layer and replace = true for Wear (Replace)",
            src.contains("host.session.wearItem(item, replace = false)") &&
                src.contains("host.session.wearItem(item, replace = true)"),
        )
        assertTrue(
            "InventoryActionBottomSheet must call takeOffWearableItem(item.id) for per-item removal",
            src.contains("host.session.takeOffWearableItem(item.id)"),
        )
    }
}
