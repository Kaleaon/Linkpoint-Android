package app.linkpoint.core

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.ViewerSessionOxpExportAdapter
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class RlvaViewNoteAndViewScriptTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val controllerId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
    private val folderId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
    private val itemId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
    private val assetId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd")
    private val taskId = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee")
    private val includeItemId = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff")
    private val includeAssetId = UUID.fromString("12121212-1212-4212-8212-121212121212")

    @Test
    fun `RlvaEngine canViewNote and canViewScript track locks, releases, clear, and OUTFIT_AND_INVENTORY classification`() {
        val engine = RlvaEngine().apply { enabled = true }

        assertEquals(RlvaCommandCategory.OUTFIT_AND_INVENTORY, RlvaEngine.classifyCommand("viewnote"))
        assertEquals(RlvaCommandCategory.OUTFIT_AND_INVENTORY, RlvaEngine.classifyCommand("viewscript"))
        assertTrue(engine.canViewNote())
        assertTrue(engine.canViewScript())

        val _ = engine.processCommand(controllerId, "Collar", "@viewnote=n")
        assertFalse(engine.canViewNote())
        assertTrue(engine.canViewScript())

        val _ = engine.processCommand(controllerId, "Collar", "@viewscript=n")
        assertFalse(engine.canViewNote())
        assertFalse(engine.canViewScript())

        val _ = engine.processCommand(controllerId, "Collar", "@viewnote=y")
        assertTrue(engine.canViewNote())
        assertFalse(engine.canViewScript())

        val _ = engine.processCommand(controllerId, "Collar", "@viewscript=y")
        assertTrue(engine.canViewNote())
        assertTrue(engine.canViewScript())

        val _ = engine.processCommand(controllerId, "Collar", "@viewnote=n,viewscript=n")
        assertFalse(engine.canViewNote())
        assertFalse(engine.canViewScript())

        val _ = engine.processCommand(controllerId, "Collar", "@clear")
        assertTrue(engine.canViewNote())
        assertTrue(engine.canViewScript())
    }

    @Test
    fun `notecard fetch, read, save, and populated create reject under @viewnote=n while estate covenant succeeds`() = runBlocking {
        val cacheDir = Files.createTempDirectory("rlva-viewnote-cache").toFile()
        val cache = DiskByteCache(cacheDir, initialMaxBytes = 1024 * 1024)
        val covenantBody = "Estate Covenant Terms"
        val rawNotecard = (
            "Linden text version 2\n{\nLLEmbeddedItems version 1\n{\ncount 0\n}\n" +
                "Text length ${covenantBody.toByteArray(Charsets.UTF_8).size}\n$covenantBody}\n"
            ).toByteArray(Charsets.UTF_8)
        cache.put("notecard_$assetId", rawNotecard)

        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
        val session = createTestViewerSession(UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL), scope, assetDiskCache = cache)
        val notices = session.notices.recordIn(scope)
        try {
            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(controllerId, "Collar", "@viewnote=n")

            val notecardItem = InventoryItem(
                id = itemId,
                parentId = folderId,
                name = "Secret Note",
                assetType = 7,
                invType = 7,
                description = "",
                assetId = assetId,
            )

            assertThrowsIllegalState { session.fetchNotecardBytesByAssetId(assetId) }
            assertThrowsIllegalState { session.fetchNotecardByAssetId(assetId) }
            assertThrowsIllegalState { session.fetchNotecardTextByAssetId(assetId) }
            assertThrowsIllegalState { session.fetchNotecard(notecardItem) }
            assertThrowsIllegalState { session.readNotecard(assetId) }
            assertThrowsIllegalState { session.fetchTaskNotecard(taskId, itemId, assetId = assetId) }
            assertThrowsIllegalState { session.fetchTaskAssetBytes(taskId, itemId, assetType = 7) }
            assertThrowsIllegalState { session.fetchTaskAssetText(taskId, itemId, assetType = 7) }
            assertThrowsIllegalState { session.saveNotecardText(notecardItem, "Updated body") }
            assertThrowsIllegalState { session.createNotecardAsync(folderId, "New Note", bodyText = "Body") }

            yield()
            val viewNoteNotices = notices.value.filterIsInstance<ViewerNotice.Error>()
                .filter { it.typedReason == SessionNoticeReason.RlvaViewNoteRestricted }
            assertTrue("Expected RlvaViewNoteRestricted notices", viewNoteNotices.size >= 10)

            // Estate covenant path bypasses @viewnote=n and succeeds cleanly from cache.
            val covenantText = session.fetchEstateCovenantText(assetId)
            assertEquals(covenantBody, covenantText)

            // OxpExportCoordinator catches blocked task notecard reads cleanly and returns null.
            val oxpSession = ViewerSessionOxpExportAdapter(session)
            assertNull(oxpSession.fetchTaskAssetBytes(taskId, itemId, assetType = 7, ownerId = null, assetId = null))
        } finally {
            scope.cancel()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `script fetch, save, preprocess include, and bulk recompile reject under @viewscript=n`() = runBlocking {
        val cacheDir = Files.createTempDirectory("rlva-viewscript-cache").toFile()
        val cache = DiskByteCache(cacheDir, initialMaxBytes = 1024 * 1024)
        cache.put("lsltext_$assetId", "default { state_entry() {} }".toByteArray(Charsets.UTF_8))
        cache.put("lsltext_$includeAssetId", "integer HELPER = 1;".toByteArray(Charsets.UTF_8))

        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
        val session = createTestViewerSession(UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL), scope, assetDiskCache = cache)
        val notices = session.notices.recordIn(scope)
        try {
            populateInventoryWithIncludeScript(session)
            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(controllerId, "Collar", "@viewscript=n")

            val taskScript = TaskInventoryItem(
                itemId = itemId,
                parentId = taskId,
                assetId = assetId,
                name = "LockedScript",
                description = "",
                assetType = 10,
                invType = 10,
            )

            assertThrowsIllegalState { session.fetchAssetText(assetId, assetType = 10) }
            assertThrowsIllegalState { session.fetchTaskAssetBytes(taskId, itemId, assetType = 10) }
            assertThrowsIllegalState { session.fetchTaskAssetText(taskId, itemId, assetType = 10) }
            assertThrowsIllegalState { session.saveTaskScript(taskId, itemId, "default {}", ScriptTarget.MONO) }
            assertThrowsIllegalState { session.saveAgentScript(itemId, "default {}", ScriptTarget.MONO) }
            assertThrowsIllegalState { session.recompileTaskScripts(taskId, listOf(taskScript), ScriptTarget.MONO) }

            // Preprocessing an LSL #include fails closed when @viewscript=n blocks fetchAssetText.
            val preprocResult = session.preprocessLslScript(
                source = "#include \"helper.lsl\"\ndefault { state_entry() {} }",
                scriptName = "main.lsl",
                config = LslPreprocessorConfig(enabled = true),
            )
            assertTrue("Expected preprocessor #include to fail closed under @viewscript=n", preprocResult.hasErrors)

            yield()
            val viewScriptNotices = notices.value.filterIsInstance<ViewerNotice.Error>()
                .filter { it.typedReason == SessionNoticeReason.RlvaViewScriptRestricted }
            assertTrue("Expected RlvaViewScriptRestricted notices", viewScriptNotices.size >= 7)

            // OxpExportCoordinator catches blocked task script reads cleanly and returns null.
            val oxpSession = ViewerSessionOxpExportAdapter(session)
            assertNull(oxpSession.fetchTaskAssetBytes(taskId, itemId, assetType = 10, ownerId = null, assetId = null))
        } finally {
            scope.cancel()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun populateInventoryWithIncludeScript(session: ViewerSession) {
        val invField = ViewerSession::class.java.getDeclaredField("_inventory")
        invField.isAccessible = true
        val flow = invField.get(session) as MutableStateFlow<InventoryState>
        val includeItem = InventoryItem(
            id = includeItemId,
            parentId = folderId,
            name = "helper.lsl",
            assetType = 10,
            invType = 10,
            description = "",
            assetId = includeAssetId,
        )
        flow.value = InventoryState(
            rootId = folderId,
            folders = mapOf(folderId to InventoryFolder(folderId, UUID(0L, 0L), "My Inventory", 8, 1)),
            items = mapOf(folderId to listOf(includeItem)),
        )
    }

    private suspend fun assertThrowsIllegalState(block: suspend () -> Unit) {
        try {
            block()
            throw AssertionError("Expected IllegalStateException to be thrown")
        } catch (_: IllegalStateException) {
            // Expected
        }
    }
}
