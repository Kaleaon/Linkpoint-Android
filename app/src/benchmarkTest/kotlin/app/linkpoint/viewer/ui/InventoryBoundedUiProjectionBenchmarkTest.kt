package app.linkpoint.viewer.ui

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import java.util.UUID

/**
 * Opt-in wall-clock microbenchmarks for bounded top-K inventory projections, picker filtering,
 * and O(1) assetId display-name lookups at 50k items.
 * Run explicitly via `./gradlew :app:benchmarkTest`.
 */
class InventoryBoundedUiProjectionBenchmarkTest {

    private fun buildSyntheticInventory50k(assetType: Int): Pair<UUID, InventoryState> {
        val rootId = UUID(1L, 0L)
        val folderCount = 500
        val itemsPerFolder = 100
        val rng = Random(42L)
        val prefixes = arrayOf("Alpha", "beta", "Gamma", "delta", "Epsilon", "zeta", "Omega", "item")

        val folders = LinkedHashMap<UUID, InventoryFolder>(folderCount + 1)
        folders[rootId] = InventoryFolder(rootId, null, "My Inventory", 8, 1)
        val items = LinkedHashMap<UUID, List<InventoryItem>>(folderCount)
        val loaded = HashSet<UUID>(folderCount + 1)
        val _ = loaded.add(rootId)

        var seq = 0L
        var firstFolderId = rootId
        for (f in 0 until folderCount) {
            val folderId = UUID(100L, f.toLong())
            if (f == 0) firstFolderId = folderId
            folders[folderId] = InventoryFolder(folderId, rootId, "Folder-$f", -1, 1)
            val _ = loaded.add(folderId)
            val folderList = ArrayList<InventoryItem>(itemsPerFolder)
            for (i in 0 until itemsPerFolder) {
                val prefix = prefixes[rng.nextInt(prefixes.size)]
                val code = rng.nextInt(1_000_000)
                val name = "$prefix-${code.toString().padStart(6, '0')}-$seq"
                val _ = folderList.add(
                    InventoryItem(
                        id = UUID(200L, seq),
                        parentId = folderId,
                        name = name,
                        assetType = assetType,
                        invType = assetType,
                        description = if (seq % 100L == 0L) "Featured marble surface" else "",
                        assetId = UUID(20L, seq),
                    ),
                )
                seq++
            }
            items[folderId] = folderList
        }
        assertEquals(folderCount * itemsPerFolder, seq.toInt())
        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = loaded,
        )
        return firstFolderId to state
    }

    @Test
    fun selectTopAttachableItemsBenchmarkAt50kItemsWithinLocaleCollationBudgetAndMatchesFullSort() {
        val (_, state) = buildSyntheticInventory50k(InventoryActionLogic.ASSET_OBJECT)
        val items = state.items

        val expectedTop100 = items.values
            .flatten()
            .sortedWith(Comparator { a, b -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name) })
            .take(100)

        var actualTop100: List<InventoryItem> = emptyList()
        repeat(8) {
            actualTop100 = InventoryActionLogic.selectTopAttachableItems(items, limit = 100)
        }
        assertEquals(expectedTop100, actualTop100)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        val timingsNs = LongArray(15)
        for (run in timingsNs.indices) {
            val startNs = System.nanoTime()
            val result = InventoryActionLogic.selectTopAttachableItems(items, limit = 100)
            blackhole.consume(result.size)
            timingsNs[run] = System.nanoTime() - startNs
            assertEquals(100, result.size)
        }
        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume attachable results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)
        timingsNs.sort()
        val medianMs = timingsNs[timingsNs.size / 2] / 1_000_000.0
        BenchmarkReporter.recordNanos(
            suite = "InventoryBoundedUiProjectionBenchmarkTest",
            metric = "select_top_attachable_50k",
            samplesNanos = timingsNs,
            unit = "ms",
        )
        // LocaleCollation (Collator.SECONDARY) is used for locale-aware sorting across 50k items
        // (~83 ms baseline on ubuntu-latest); tighter regression gating is enforced via
        // BenchmarkReporter + tools/ci/benchmark_baseline.json.
        assertTrue(
            "Expected selectTopAttachableItems at 50k items to run within LocaleCollation budget (< 160.0 ms), measured median ${"%.2f".format(medianMs)} ms",
            medianMs < 160.0,
        )
    }

    @Test
    fun filterAddToTaskInventoryCandidatesBenchmarkAt50kItemsWithinLocaleCollationBudgetAndMatchesFullSort() {
        val (_, state) = buildSyntheticInventory50k(InventoryActionLogic.ASSET_OBJECT)

        val expectedTop80 = state.items.values
            .flatten()
            .sortedWith(Comparator { a, b -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name) })
            .take(80)

        var actualTop80: List<InventoryItem> = emptyList()
        repeat(8) {
            actualTop80 = filterAddToTaskInventoryCandidates(state, "")
        }
        assertEquals(expectedTop80, actualTop80)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        val timingsNs = LongArray(15)
        for (run in timingsNs.indices) {
            val startNs = System.nanoTime()
            val result = filterAddToTaskInventoryCandidates(state, "")
            blackhole.consume(result.size)
            timingsNs[run] = System.nanoTime() - startNs
            assertEquals(80, result.size)
        }
        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume task inventory results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)
        timingsNs.sort()
        val medianMs = timingsNs[timingsNs.size / 2] / 1_000_000.0
        BenchmarkReporter.recordNanos(
            suite = "InventoryBoundedUiProjectionBenchmarkTest",
            metric = "filter_add_to_task_50k",
            samplesNanos = timingsNs,
            unit = "ms",
        )
        // LocaleCollation (Collator.SECONDARY) is used for locale-aware sorting across 50k items
        // (~78 ms baseline on ubuntu-latest); tighter regression gating is enforced via
        // BenchmarkReporter + tools/ci/benchmark_baseline.json.
        assertTrue(
            "Expected filterAddToTaskInventoryCandidates at 50k items to run within LocaleCollation budget (< 160.0 ms), measured median ${"%.2f".format(medianMs)} ms",
            medianMs < 160.0,
        )
    }

    @Test
    fun filterPickerEntriesAndAssetDisplayNameMapLookupBenchmarkAt50kItems() {
        val (firstFolderId, state) = buildSyntheticInventory50k(InventoryActionLogic.ASSET_TEXTURE)

        // Warm up and benchmark global picker search at 50k items
        repeat(8) {
            val _ = BuildStudioTextureLogic.filterPickerEntries(
                state = state,
                currentFolderId = firstFolderId,
                assetType = InventoryActionLogic.ASSET_TEXTURE,
                query = "marble",
            )
        }
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        val pickerTimingsNs = LongArray(15)
        for (run in pickerTimingsNs.indices) {
            val startNs = System.nanoTime()
            val res = BuildStudioTextureLogic.filterPickerEntries(
                state = state,
                currentFolderId = firstFolderId,
                assetType = InventoryActionLogic.ASSET_TEXTURE,
                query = "marble",
            )
            blackhole.consume(res.items.size)
            pickerTimingsNs[run] = System.nanoTime() - startNs
            assertEquals(500, res.items.size)
        }
        pickerTimingsNs.sort()
        val pickerMedianMs = pickerTimingsNs[pickerTimingsNs.size / 2] / 1_000_000.0
        BenchmarkReporter.recordNanos(
            suite = "InventoryBoundedUiProjectionBenchmarkTest",
            metric = "filter_picker_entries_50k",
            samplesNanos = pickerTimingsNs,
            unit = "ms",
        )
        assertTrue(
            "Expected filterPickerEntries at 50k items to run in < 50.0 ms, measured median ${"%.2f".format(pickerMedianMs)} ms",
            pickerMedianMs < 50.0,
        )

        // Precompute assetId -> displayName map once and verify O(1) lookup speed vs linear scan
        val nameMap = BuildStudioTextureLogic.buildAssetDisplayNameMap(state)
        assertEquals(50_000, nameMap.size)
        val probeIds = Array(100) { idx -> UUID(20L, 49_900L + idx) }

        val lookupPassesPerSample = 50
        repeat(50) {
            for (id in probeIds) {
                val _ = BuildStudioTextureLogic.resolveAssetDisplayName(nameMap, id)
            }
        }
        val mapLookupTimingsNs = LongArray(31)
        for (run in mapLookupTimingsNs.indices) {
            val startNs = System.nanoTime()
            var hits = 0
            repeat(lookupPassesPerSample) {
                for (id in probeIds) {
                    val resolved = BuildStudioTextureLogic.resolveAssetDisplayName(nameMap, id)
                    if (resolved != null) hits++
                    blackhole.consume(resolved)
                }
            }
            mapLookupTimingsNs[run] = (System.nanoTime() - startNs) / lookupPassesPerSample
            assertEquals(probeIds.size * lookupPassesPerSample, hits)
        }
        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume picker and lookup results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)
        mapLookupTimingsNs.sort()
        val mapLookupMedianMs = mapLookupTimingsNs[mapLookupTimingsNs.size / 2] / 1_000_000.0
        BenchmarkReporter.recordNanos(
            suite = "InventoryBoundedUiProjectionBenchmarkTest",
            metric = "asset_display_name_100_lookups_50k",
            samplesNanos = mapLookupTimingsNs,
            unit = "ms",
        )
        assertTrue(
            "Expected 100 O(1) assetId map lookups at 50k items to run in < 0.25 ms, measured median ${"%.4f".format(mapLookupMedianMs)} ms",
            mapLookupMedianMs < 0.25,
        )
    }
}
