package app.linkpoint.core

import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryParser
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.AreaSearchSortMode
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.UUID

class CoreLocaleCollationSortingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class LocaleSortCase(
        val locale: Locale,
        val unsorted: List<String>,
        val expected: List<String>,
    )

    private val localeCases = listOf(
        LocaleSortCase(
            locale = Locale.forLanguageTag("de"),
            unsorted = listOf("Zebra", "Äpfel", "Alpha"),
            expected = listOf("Alpha", "Äpfel", "Zebra"),
        ),
        LocaleSortCase(
            locale = Locale.forLanguageTag("fr"),
            unsorted = listOf("Zèbre", "Éclair", "Café"),
            expected = listOf("Café", "Éclair", "Zèbre"),
        ),
        LocaleSortCase(
            locale = Locale.forLanguageTag("ru"),
            unsorted = listOf("Яна", "Елена", "Ёжик"),
            expected = listOf("Ёжик", "Елена", "Яна"),
        ),
        LocaleSortCase(
            locale = Locale.forLanguageTag("zh-CN"),
            unsorted = listOf("深圳", "上海", "北京"),
            expected = listOf("北京", "上海", "深圳"),
        ),
        LocaleSortCase(
            locale = Locale.forLanguageTag("ar"),
            unsorted = listOf("زيد", "أمل", "بدر"),
            expected = listOf("أمل", "بدر", "زيد"),
        ),
    )

    private inline fun withDefaultLocale(locale: Locale, block: () -> Unit) {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(locale)
            block()
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun landmarkItem(
        parentId: UUID,
        name: String,
        id: UUID = UUID.randomUUID(),
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = ViewerSession.FT_LANDMARK,
        invType = ViewerSession.FT_LANDMARK,
        description = "",
        assetId = UUID.randomUUID(),
    )

    @Test
    fun extractFavoriteLandmarksUsesLocaleCollationAndPreservesCustomOrder() {
        for (case in localeCases) {
            withDefaultLocale(case.locale) {
                val rootId = UUID.randomUUID()
                val favId = UUID.randomUUID()
                val items = case.unsorted.map { name -> landmarkItem(parentId = favId, name = name) }
                val state = InventoryState(
                    rootId = rootId,
                    folders = mapOf(
                        rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                        favId to InventoryFolder(id = favId, parentId = rootId, name = "Favorites", typeDefault = 23, version = 1),
                    ),
                    items = mapOf(favId to items),
                    loaded = setOf(rootId, favId),
                )

                val defaultSorted = state.extractFavoriteLandmarks().map { it.name }
                assertEquals("Default favorite landmarks order failed for ${case.locale}", case.expected, defaultSorted)

                // Pin the last expected item first via customOrder; remaining items must still follow LocaleCollation
                val pinned = items.first { it.name == case.expected.last() }
                val customSorted = state.extractFavoriteLandmarks(customOrder = listOf(pinned.id)).map { it.name }
                val expectedWithPin = listOf(pinned.name) + case.expected.filterNot { it == pinned.name }
                assertEquals("Custom-ordered favorite landmarks failed for ${case.locale}", expectedWithPin, customSorted)
            }
        }
    }

    @Test
    fun extractLandmarkFolderTreeUsesLocaleCollationForRootSubfoldersAndOtherLandmarks() {
        for (case in localeCases) {
            withDefaultLocale(case.locale) {
                val rootId = UUID.randomUUID()
                val landmarksRootId = UUID.randomUUID()
                val otherFolderId = UUID.randomUUID()

                val subfolders = case.unsorted.map { name ->
                    InventoryFolder(id = UUID.randomUUID(), parentId = landmarksRootId, name = name, typeDefault = -1, version = 1)
                }
                val rootLandmarks = case.unsorted.map { name ->
                    landmarkItem(parentId = landmarksRootId, name = name)
                }
                val otherLandmarks = case.unsorted.map { name ->
                    landmarkItem(parentId = otherFolderId, name = name)
                }

                val foldersMap = buildMap<UUID, InventoryFolder> {
                    put(rootId, InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1))
                    put(landmarksRootId, InventoryFolder(id = landmarksRootId, parentId = rootId, name = "Landmarks", typeDefault = 3, version = 1))
                    put(otherFolderId, InventoryFolder(id = otherFolderId, parentId = rootId, name = "Objects", typeDefault = 6, version = 1))
                    for (sub in subfolders) {
                        put(sub.id, sub)
                    }
                }
                val state = InventoryState(
                    rootId = rootId,
                    folders = foldersMap,
                    items = mapOf(
                        landmarksRootId to rootLandmarks,
                        otherFolderId to otherLandmarks,
                    ),
                    loaded = foldersMap.keys,
                )

                val tree = state.extractLandmarkFolderTree()
                assertEquals(
                    "Root landmarks order failed for ${case.locale}",
                    case.expected,
                    tree.rootLandmarks.map { it.name },
                )
                assertEquals(
                    "Subfolder order failed for ${case.locale}",
                    case.expected,
                    tree.subfolders.map { it.name },
                )
                val otherNode = requireNotNull(tree.otherFoldersNode) { "Expected virtual Other Folders node for ${case.locale}" }
                assertEquals(
                    "Other landmarks order failed for ${case.locale}",
                    case.expected,
                    otherNode.directLandmarks.map { it.name },
                )
            }
        }
    }

    @Test
    fun parseTaskInventoryPreservesScriptFirstGroupingAndUsesLocaleCollation() {
        fun buildTaskInventoryText(entries: List<Pair<String, String>>): String = buildString {
            appendLine("inv_object 0")
            appendLine("{")
            appendLine("}")
            for ((type, name) in entries) {
                appendLine("inv_item 0")
                appendLine("{")
                appendLine("  item_id ${UUID.randomUUID()}")
                appendLine("  parent_id ${UUID(0L, 0L)}")
                appendLine("  type $type")
                appendLine("  inv_type $type")
                appendLine("  name $name|")
                appendLine("}")
            }
        }

        for (case in localeCases) {
            withDefaultLocale(case.locale) {
                val raw = buildTaskInventoryText(
                    case.unsorted.map { "notecard" to it } +
                        case.unsorted.map { "lsltext" to it },
                )
                val parsed = TaskInventoryParser.parse(raw)
                val scriptNames = parsed.filter { it.isScript }.map { it.name }
                val nonScriptNames = parsed.filterNot { it.isScript }.map { it.name }
                assertEquals(
                    "Scripts must appear before non-scripts for ${case.locale}",
                    case.expected + case.expected,
                    parsed.map { it.name },
                )
                assertEquals("Script order failed for ${case.locale}", case.expected, scriptNames)
                assertEquals("Non-script order failed for ${case.locale}", case.expected, nonScriptNames)
            }
        }
    }

    @Test
    fun applyAgentGroupListAndGroupNamesUseLocaleCollation() {
        for (case in localeCases) {
            withDefaultLocale(case.locale) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val session = createTestViewerSession(
                        http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
                        scope = scope,
                    )
                    val groups = case.unsorted.map { name ->
                        GroupInfo(id = UUID.randomUUID(), name = name, acceptNotices = true)
                    }
                    session.applyAgentGroupList(groups)
                    assertEquals(
                        "applyAgentGroupList order failed for ${case.locale}",
                        case.expected,
                        session.groups.value.map { it.name },
                    )

                    // Update names in reverse order via applyGroupNames and verify LocaleCollation re-sort
                    val reversedUpdates = groups.mapIndexed { idx, group ->
                        group.id to case.unsorted[case.unsorted.lastIndex - idx]
                    }.toMap()
                    session.applyGroupNames(reversedUpdates)
                    assertEquals(
                        "applyGroupNames order failed for ${case.locale}",
                        case.expected,
                        session.groups.value.map { it.name },
                    )
                } finally {
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun areaSearchSortModeNameUsesLocaleCollation() {
        val refPos = Vec3(128f, 128f, 30f)
        for (case in localeCases) {
            withDefaultLocale(case.locale) {
                val scene = SceneStore()
                val inspectById = HashMap<UUID, ObjectInspectInfo>()
                case.unsorted.forEachIndexed { idx, name ->
                    val fullId = UUID(100L, idx.toLong() + 1L)
                    scene.putForTest(
                        SimObject(
                            localId = idx.toLong() + 1L,
                            fullId = fullId,
                            pcode = PCode.PRIM,
                            position = Vec3(130f + idx, 128f, 30f),
                        ),
                    )
                    inspectById[fullId] = ObjectInspectInfo(
                        objectId = fullId,
                        name = name,
                    )
                }
                val results = AreaSearchEngine.search(
                    scene = scene,
                    referencePos = refPos,
                    query = AreaSearchQuery(sortMode = AreaSearchSortMode.NAME),
                    inspectLookup = { _, fullId -> fullId?.let(inspectById::get) },
                )
                assertEquals(
                    "AreaSearch NAME sort failed for ${case.locale}",
                    case.expected,
                    results.map { it.name },
                )
            }
        }
    }
}
