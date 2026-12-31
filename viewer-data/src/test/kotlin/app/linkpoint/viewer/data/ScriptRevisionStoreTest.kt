package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

/** Behavioral tests for the grid- and hashed-account-scoped [ScriptRevisionStore]. */
class ScriptRevisionStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newStore(
        maxPerScript: Int = ScriptRevisionStore.DEFAULT_MAX_REVISIONS_PER_SCRIPT,
        maxTotalBytes: Long = ScriptRevisionStore.DEFAULT_MAX_TOTAL_BYTES,
    ): Pair<ScriptRevisionStore, File> {
        val root = tempFolder.newFolder("script-revisions-${UUID.randomUUID()}")
        return ScriptRevisionStore(
            rootDir = root,
            maxRevisionsPerScript = maxPerScript,
            maxTotalBytes = maxTotalBytes,
        ) to root
    }

    @Test
    fun recordAndListRevisionsInReverseChronologicalOrderAcrossRestart() {
        val (store, root) = newStore()
        val account = "agni_${"a".repeat(64)}"
        val key = ScriptRevisionKey.Inventory(UUID.fromString("11111111-2222-4333-8444-555555555555"))

        val r1 = store.record(
            accountKey = account,
            key = key,
            source = "default { state_entry() { llSay(0, \"v1\"); } }",
            kind = ScriptRevisionKind.AUTOSAVE,
            target = "MONO",
            timestampMs = 1_000L,
        )
        val r2 = store.record(
            accountKey = account,
            key = key,
            source = "default { state_entry() { llSay(0, \"v2\"); } }",
            kind = ScriptRevisionKind.PRE_SAVE,
            target = "MONO",
            timestampMs = 2_000L,
        )
        val r3 = store.record(
            accountKey = account,
            key = key,
            source = "default { state_entry() { llSay(0, \"v2\"); } }",
            kind = ScriptRevisionKind.POST_COMPILE,
            target = "MONO",
            compileOutcome = ScriptCompileOutcome.SUCCESS,
            errorCount = 0,
            timestampMs = 3_000L,
        )
        assertNotNull(r1)
        assertNotNull(r2)
        assertNotNull(r3)

        // Simulate app restart with a fresh store instance pointed at the same root directory.
        val reopened = ScriptRevisionStore(root)
        val listed = reopened.listRevisions(account, key)
        assertEquals(3, listed.size)
        assertEquals(ScriptRevisionKind.POST_COMPILE, listed[0].kind)
        assertEquals(ScriptCompileOutcome.SUCCESS, listed[0].compileOutcome)
        assertEquals(3_000L, listed[0].timestampMs)
        assertEquals(ScriptRevisionKind.PRE_SAVE, listed[1].kind)
        assertEquals(ScriptRevisionKind.AUTOSAVE, listed[2].kind)
        assertEquals("default { state_entry() { llSay(0, \"v1\"); } }", listed[2].source)
    }

    @Test
    fun deduplicatesConsecutiveIdenticalAutosavesButPreservesPreSaveAndPostCompile() {
        val (store, _) = newStore()
        val account = "agni_${"b".repeat(64)}"
        val key = ScriptRevisionKey.Task(
            taskId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001"),
            itemId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000002"),
        )

        val auto1 = store.record(account, key, "ll.Say(0, \"hi\")", ScriptRevisionKind.AUTOSAVE, "SLUA", timestampMs = 100L)
        val auto2 = store.record(account, key, "ll.Say(0, \"hi\")", ScriptRevisionKind.AUTOSAVE, "SLUA", timestampMs = 200L)
        assertNotNull(auto1)
        assertNotNull(auto2)
        assertEquals(auto1!!.id, auto2!!.id)
        assertEquals(1, store.listRevisions(account, key).size)

        val preSave = store.record(account, key, "ll.Say(0, \"hi\")", ScriptRevisionKind.PRE_SAVE, "SLUA", timestampMs = 300L)
        val postFail = store.record(
            accountKey = account,
            key = key,
            source = "ll.Say(0, \"hi\")",
            kind = ScriptRevisionKind.POST_COMPILE,
            target = "SLUA",
            compileOutcome = ScriptCompileOutcome.FAILURE,
            errorCount = 2,
            timestampMs = 400L,
        )
        assertNotNull(preSave)
        assertNotNull(postFail)
        val revisions = store.listRevisions(account, key)
        assertEquals(3, revisions.size)
        assertEquals(2, revisions.first().errorCount)
        assertEquals(ScriptCompileOutcome.FAILURE, revisions.first().compileOutcome)
        assertEquals("SLUA", revisions.first().target)
    }

    @Test
    fun isolatesAccountsAndGridsAndNeverWritesRawAccountNameToDisk() {
        val (store, root) = newStore()
        val rawAccountA = "Alice Resident@secondlife"
        val rawAccountB = "Bob Resident@secondlife"
        val key = ScriptRevisionKey.Inventory(UUID.randomUUID())

        assertNotNull(store.record(rawAccountA, key, "// alice", ScriptRevisionKind.AUTOSAVE, "MONO", timestampMs = 10L))
        assertNotNull(store.record(rawAccountB, key, "// bob", ScriptRevisionKind.AUTOSAVE, "MONO", timestampMs = 20L))

        val aliceList = store.listRevisions(rawAccountA, key)
        val bobList = store.listRevisions(rawAccountB, key)
        assertEquals(listOf("// alice"), aliceList.map { it.source })
        assertEquals(listOf("// bob"), bobList.map { it.source })

        // Verify no raw account name appears in any path on disk.
        val allPaths = root.walkTopDown().map { it.absolutePath }.toList()
        assertTrue(allPaths.none { it.contains("Alice", ignoreCase = true) })
        assertTrue(allPaths.none { it.contains("Bob", ignoreCase = true) })

        // Verify canonical grid isolation.
        val agniScope = "agni_${"c".repeat(64)}"
        val aditiScope = "aditi_${"c".repeat(64)}"
        assertNotNull(store.record(agniScope, key, "// agni", ScriptRevisionKind.AUTOSAVE, "MONO", timestampMs = 30L))
        assertNotNull(store.record(aditiScope, key, "// aditi", ScriptRevisionKind.AUTOSAVE, "MONO", timestampMs = 40L))

        store.clearGrid("agni")
        assertTrue(store.listRevisions(agniScope, key).isEmpty())
        assertEquals(listOf("// aditi"), store.listRevisions(aditiScope, key).map { it.source })
    }

    @Test
    fun enforcesPerScriptCountLimitAndGlobalByteQuota() {
        val (store, _) = newStore(maxPerScript = 3, maxTotalBytes = 1024L * 1024L)
        val account = "agni_${"d".repeat(64)}"
        val key = ScriptRevisionKey.Inventory(UUID.randomUUID())

        for (i in 1..5) {
            assertNotNull(
                store.record(
                    accountKey = account,
                    key = key,
                    source = "// rev $i",
                    kind = ScriptRevisionKind.PRE_SAVE,
                    target = "LSL2",
                    timestampMs = i * 1_000L,
                ),
            )
        }
        val listed = store.listRevisions(account, key)
        assertEquals(3, listed.size)
        assertEquals(listOf("// rev 5", "// rev 4", "// rev 3"), listed.map { it.source })

        // Now enforce a tight global byte budget across two accounts; oldest revisions evict first.
        val account2 = "agni_${"e".repeat(64)}"
        val bigBody = "a".repeat(2_000)
        assertNotNull(store.record(account2, key, bigBody, ScriptRevisionKind.PRE_SAVE, "MONO", timestampMs = 10_000L))
        val singleBigSize = store.totalBytesOnDisk()
        store.updateLimits(maxRevisionsPerScript = 3, maxTotalBytes = singleBigSize / 2)
        // Only the newest revisions fitting under budget (or none older than newest) remain.
        assertTrue(store.totalBytesOnDisk() <= singleBigSize / 2)
    }

    @Test
    fun failsClosedOnCorruptTruncatedOrOversizedFiles() {
        val (store, root) = newStore()
        val account = "agni_${"f".repeat(64)}"
        val key = ScriptRevisionKey.Inventory(UUID.randomUUID())

        val valid = store.record(account, key, "// ok", ScriptRevisionKind.AUTOSAVE, "MONO", timestampMs = 1_000L)
        assertNotNull(valid)

        // Write corrupt and mismatched files alongside the valid revision.
        val scriptDir = File(store.dirForAccount(account)!!, key.storageKey)
        File(scriptDir, "corrupt-1.rev").writeText("not-a-valid-header\ngarbage\n", Charsets.UTF_8)
        File(scriptDir, "corrupt-2.rev").writeText(
            "linkpoint-script-revision-v1\nid\nwrong-key\n1000\nAUTOSAVE\nNONE\nMONO\n0\n!!!notbase64!!!\n",
            Charsets.UTF_8,
        )

        val listed = store.listRevisions(account, key)
        assertEquals(1, listed.size)
        assertEquals("// ok", listed.single().source)

        // Reject blank account key and oversized source without throwing.
        assertNull(store.record("   ", key, "// blank", ScriptRevisionKind.AUTOSAVE, "MONO"))
        assertNull(
            store.record(
                account,
                key,
                "x".repeat(ScriptRevisionStore.MAX_SOURCE_CHARS + 1),
                ScriptRevisionKind.AUTOSAVE,
                "MONO",
            ),
        )
        assertFalse(root.walkTopDown().any { it.name.endsWith(".tmp") })
    }
}
