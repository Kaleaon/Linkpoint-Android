package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpResponse
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.AisTransport
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure-JVM benchmark for [AisClient] link fetch/mutation/version-update cycles and
 * [CofSyncCoordinator] serialized Current Outfit Folder synchronization.
 */
class InventorySyncBenchmarkTest {

    /**
     * Deterministic in-memory [AisTransport] that parses incoming LLSD XML payloads,
     * allocates deterministic link/folder UUIDs, and emits realistic AISv3 LLSD XML responses
     * with `_categories_versions` updates.
     */
    private class DeterministicAisTransport(
        private val cofId: UUID,
    ) : AisTransport {
        private val idSeq = AtomicLong(1L)
        private val cofVersion = AtomicInteger(10)

        override suspend fun execute(
            method: String,
            url: String,
            body: String?,
            headers: Map<String, String>,
        ): AisHttpResponse {
            val nextVersion = cofVersion.incrementAndGet()
            return when {
                method == "POST" && url.contains("/category/") -> {
                    val parsed = body?.let { Llsd.parseXml(it).asLlsdMap() }
                    val links = (parsed?.get("links") as? List<*>).orEmpty()
                    val createdLinks = links.map { entry ->
                        val map = entry.asLlsdMap().orEmpty()
                        val newId = UUID(0xA150_0000L, idSeq.getAndIncrement())
                        mapOf(
                            "item_id" to newId,
                            "parent_id" to cofId,
                            "linked_id" to (map["linked_id"] ?: Llsd.NIL_UUID),
                            "name" to (map["name"]?.toString() ?: "Link"),
                            "type" to (map["type"] ?: ViewerSession.AT_LINK),
                        )
                    }
                    val respMap = mapOf(
                        "_embedded" to mapOf("links" to createdLinks),
                        "_categories_versions" to mapOf(cofId.toString() to nextVersion),
                    )
                    AisHttpResponse(statusCode = 200, body = Llsd.toXml(respMap))
                }

                method == "PATCH" && url.contains("/item/") -> {
                    val itemId = url.substringAfter("/item/").substringBefore('?')
                    val _ = body?.let { Llsd.parseXml(it) }
                    val respMap = mapOf(
                        "item_id" to itemId,
                        "_categories_versions" to mapOf(cofId.toString() to nextVersion),
                    )
                    AisHttpResponse(statusCode = 200, body = Llsd.toXml(respMap))
                }

                method == "GET" && url.contains("/item/") -> {
                    val itemId = url.substringAfter("/item/").substringBefore('?')
                    val respMap = mapOf(
                        "item_id" to itemId,
                        "parent_id" to cofId,
                        "name" to "Bench Link Item",
                        "desc" to "@00",
                    )
                    AisHttpResponse(statusCode = 200, body = Llsd.toXml(respMap))
                }

                method == "DELETE" && url.contains("/item/") -> {
                    val respMap = mapOf(
                        "_categories_versions" to mapOf(cofId.toString() to nextVersion),
                    )
                    AisHttpResponse(statusCode = 200, body = Llsd.toXml(respMap))
                }

                else -> AisHttpResponse(statusCode = 200, body = Llsd.toXml(emptyMap<String, Any?>()))
            }
        }
    }

    @Test
    fun benchmarkAisClientAndCofSyncCycles() = runBlocking {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000100")
        val outfitFolder = InventoryFolder(
            id = outfitFolderId,
            parentId = rootId,
            name = "Bench Outfit",
            typeDefault = -1,
            version = 1,
        )

        val wearableItems = List(12) { idx ->
            InventoryItem(
                id = UUID(0x3000_0000L, idx.toLong() + 1L),
                parentId = outfitFolderId,
                name = "Wearable #$idx",
                assetType = 5,
                invType = 18,
                description = "bench-wearable",
                assetId = UUID(0x4000_0000L, idx.toLong() + 1L),
            )
        }
        val linkRequests = wearableItems.map { item ->
            AisLinkRequest(
                targetId = item.id.toString(),
                assetType = ViewerSession.AT_LINK,
                invType = item.invType,
                name = item.name,
                description = "@00",
            )
        }

        val transport = DeterministicAisTransport(cofId)
        val versionUpdatesObserved = AtomicInteger(0)
        val aisClient = AisClient(
            transport = transport,
            capabilityUrl = "https://ais.bench.invalid/v3",
            delayFn = {},
            onFolderVersionsUpdated = { versions ->
                if (versions.isNotEmpty()) {
                    val _ = versionUpdatesObserved.incrementAndGet()
                }
            },
        )
        val repository = InventoryRepository(
            aisClient = aisClient,
            udpDataSource = UdpInventoryDataSource(),
        )

        val warmupIterations = 10
        val samples = 40

        // Benchmark 1: AIS3 batch link create + fetch + property update + delete + version updates
        suspend fun runAisCycle(): Int {
            val createResult = aisClient.createLinksWithVersions(cofId.toString(), linkRequests)
            val createdIds = createResult.value.filterNotNull()
            assertEquals(linkRequests.size, createdIds.size)
            assertTrue(createResult.updatedCategoryVersions.containsKey(cofId.toString()))

            val fetched = aisClient.getItem(createdIds.first())
            assertTrue(fetched.contains("Bench Link Item"))

            val updateResult = aisClient.updateItemPropertiesWithVersions(
                itemId = createdIds.first(),
                update = InventoryItemPropertiesUpdate(description = "@01"),
            )
            assertTrue(updateResult.updatedCategoryVersions.containsKey(cofId.toString()))

            var deleted = 0
            for (id in createdIds) {
                val delRes = aisClient.deleteItemWithVersions(id)
                assertTrue(delRes.value)
                deleted++
            }
            return deleted
        }

        // Benchmark 2: CofSyncCoordinator fetch -> syncAddItems (replace outfit) -> removeLinksMatching
        suspend fun runCofSyncCycle(): Int {
            val existingLinks = wearableItems.take(8).mapIndexed { idx, target ->
                InventoryItem(
                    id = UUID(0x5000_0000L, idx.toLong() + 1L),
                    parentId = cofId,
                    name = target.name,
                    assetType = ViewerSession.AT_LINK,
                    invType = target.invType,
                    description = "@00",
                    assetId = target.id,
                )
            }
            val initialFolders = mapOf(
                rootId to InventoryFolder(rootId, Llsd.NIL_UUID, "My Inventory", 8, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                outfitFolderId to outfitFolder,
            )
            val inventoryFlow = MutableStateFlow(
                InventoryState(
                    rootId = rootId,
                    folders = initialFolders,
                    items = emptyMap(),
                    loaded = emptySet(),
                ),
            )
            val cofVersionUpdates = AtomicInteger(0)
            val coordinator = CofSyncCoordinator(
                mutex = Mutex(),
                currentCofId = { cofId },
                inventoryFlow = inventoryFlow,
                fetchFolder = { folderId ->
                    inventoryFlow.value = inventoryFlow.value.copy(
                        items = inventoryFlow.value.items + (folderId to existingLinks),
                        loaded = inventoryFlow.value.loaded + folderId,
                    )
                },
                repositoryProvider = { repository },
                onUpdatedCategoryVersions = { versions ->
                    if (versions.isNotEmpty()) {
                        val _ = cofVersionUpdates.incrementAndGet()
                    }
                },
                canFetchCof = { true },
            )

            assertTrue(coordinator.ensureCofLoaded(cofId))
            val newOutfitItems = wearableItems.drop(4) // 8 items replacing 8 existing links
            val replacedTargets = existingLinks.mapNotNull { it.assetId }.toSet()
            val orderDescs = newOutfitItems.associate { it.id to "@00" }

            val synced = coordinator.syncAddItems(
                itemsToLink = newOutfitItems,
                replacedItemIds = replacedTargets,
                baseOutfitFolder = outfitFolder,
                wearableOrderDescriptions = orderDescs,
            )
            assertTrue("Expected COF syncAddItems to succeed", synced)
            assertTrue("Expected COF version updates", cofVersionUpdates.get() > 0)

            val removed = coordinator.removeLinksMatching(
                cofId = cofId,
                targetOrLinkIds = newOutfitItems.take(4).map { it.id }.toSet(),
            )
            assertTrue("Expected COF removeLinksMatching to succeed", removed)
            return inventoryFlow.value.items[cofId].orEmpty().size
        }

        // Warmup
        repeat(warmupIterations) {
            val _ = runAisCycle()
            val _ = runCofSyncCycle()
        }

        val aisSamplesNs = LongArray(samples)
        val cofSamplesNs = LongArray(samples)
        var checksum = 0

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            checksum += runAisCycle()
            aisSamplesNs[s] = System.nanoTime() - t0

            val t1 = System.nanoTime()
            checksum += runCofSyncCycle()
            cofSamplesNs[s] = System.nanoTime() - t1
        }

        assertTrue("Expected positive checksum", checksum > 0)
        assertTrue("Expected observed AIS folder version updates", versionUpdatesObserved.get() > 0)

        BenchmarkReporter.recordNanos(
            suite = "InventorySyncBenchmarkTest",
            metric = "ais_batch_link_and_version_cycle",
            samplesNanos = aisSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "InventorySyncBenchmarkTest",
            metric = "cof_sync_replace_outfit_cycle",
            samplesNanos = cofSamplesNs,
            unit = "ms",
        )
    }
}
