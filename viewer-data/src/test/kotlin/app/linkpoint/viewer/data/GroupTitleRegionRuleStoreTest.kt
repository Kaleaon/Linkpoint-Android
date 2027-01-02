package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class GroupTitleRegionRuleStoreTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun reducerNormalizesRegionsResolvesFallbackAndTogglesDefault() {
        val groupA = UUID.randomUUID()
        val roleA = UUID.randomUUID()
        val groupB = UUID.randomUUID()
        val roleB = UUID.randomUUID()

        var snapshot = GroupTitleRegionRulesSnapshot()
        assertNull(GroupTitleRegionRuleReducer.resolveForRegion(snapshot, "Ahern"))

        snapshot = GroupTitleRegionRuleReducer.assignRegion(snapshot, "  Ahern  ", groupA, roleA)
        snapshot = GroupTitleRegionRuleReducer.toggleDefault(snapshot, groupB, roleB)

        assertEquals(
            GroupTitleAssignment(groupA, roleA),
            GroupTitleRegionRuleReducer.resolveForRegion(snapshot, "AHERN"),
        )
        assertEquals(
            GroupTitleAssignment(groupB, roleB),
            GroupTitleRegionRuleReducer.resolveForRegion(snapshot, "Morris"),
        )

        val disabled = GroupTitleRegionRuleReducer.setAutoSwitchEnabled(snapshot, false)
        assertNull(GroupTitleRegionRuleReducer.resolveForRegion(disabled, "Ahern"))
        assertNull(GroupTitleRegionRuleReducer.resolveForRegion(disabled, "Morris"))

        val clearedRegion = GroupTitleRegionRuleReducer.clearRegion(snapshot, "ahern")
        assertEquals(
            GroupTitleAssignment(groupB, roleB),
            GroupTitleRegionRuleReducer.resolveForRegion(clearedRegion, "Ahern"),
        )

        val clearedDefault = GroupTitleRegionRuleReducer.toggleDefault(clearedRegion, groupB, roleB)
        assertNull(clearedDefault.defaultAssignment)
        assertTrue(clearedDefault.isDefaultEmpty())
    }

    @Test
    fun storePersistsPerAccountAndGridScopeIndependently() {
        val root = tempFolder.newFolder("group_title_rules")
        val store = GroupTitleRegionRuleStore(root)

        val agniScope = "agni_${"a".repeat(64)}"
        val aditiScope = "aditi_${"b".repeat(64)}"

        val group1 = UUID.randomUUID()
        val role1 = UUID.randomUUID()
        val group2 = UUID.randomUUID()
        val role2 = UUID.randomUUID()

        val agniSnapshot = GroupTitleRegionRuleReducer.assignRegion(
            GroupTitleRegionRuleReducer.setDefault(
                GroupTitleRegionRulesSnapshot(autoSwitchEnabled = true),
                GroupTitleAssignment(group2, role2),
            ),
            regionName = "Ahern",
            groupId = group1,
            roleId = role1,
        )
        val aditiSnapshot = GroupTitleRegionRuleReducer.setAutoSwitchEnabled(
            GroupTitleRegionRuleReducer.assignRegion(
                GroupTitleRegionRulesSnapshot(),
                regionName = "Morris",
                groupId = group2,
                roleId = role2,
            ),
            enabled = false,
        )

        store.save(agniScope, agniSnapshot)
        store.save(aditiScope, aditiSnapshot)

        val reloadedAgni = store.load(agniScope)
        val reloadedAditi = store.load(aditiScope)

        assertEquals(agniSnapshot, reloadedAgni)
        assertEquals(aditiSnapshot, reloadedAditi)
        assertFalse(reloadedAditi.autoSwitchEnabled)

        store.clearGrid("aditi")
        assertEquals(GroupTitleRegionRulesSnapshot(), store.load(aditiScope))
        assertEquals(agniSnapshot, store.load(agniScope))

        store.clearAccount(agniScope)
        assertEquals(GroupTitleRegionRulesSnapshot(), store.load(agniScope))
    }

    @Test
    fun savingDefaultEmptySnapshotDeletesPersistedFile() {
        val root = tempFolder.newFolder("group_title_rules_prune")
        val store = GroupTitleRegionRuleStore(root)
        val scope = "agni_${"c".repeat(64)}"
        val groupId = UUID.randomUUID()
        val roleId = UUID.randomUUID()

        store.save(
            scope,
            GroupTitleRegionRuleReducer.assignRegion(
                GroupTitleRegionRulesSnapshot(),
                "Ahern",
                groupId,
                roleId,
            ),
        )
        val persistedFile = store.fileForAccount(scope)!!
        assertTrue(persistedFile.isFile)

        store.save(scope, GroupTitleRegionRulesSnapshot())
        assertFalse(persistedFile.exists())
    }

    @Test
    fun decodeIgnoresMalformedJsonAndInvalidUuidEntries() {
        assertNull(GroupTitleRegionRuleStore.decode("{ not valid json"))

        val validGroup = UUID.randomUUID()
        val validRole = UUID.randomUUID()
        val raw = """
            {
              "schemaVersion": 1,
              "autoSwitchEnabled": true,
              "defaultAssignment": { "groupId": "not-a-uuid", "roleId": "$validRole" },
              "regionRules": [
                { "regionName": "Bad", "groupId": "bad", "roleId": "$validRole" },
                { "regionName": "Ahern", "groupId": "$validGroup", "roleId": "$validRole" }
              ]
            }
        """.trimIndent()
        val decoded = GroupTitleRegionRuleStore.decode(raw)!!
        assertNull(decoded.defaultAssignment)
        assertEquals(1, decoded.regionRules.size)
        assertEquals(
            GroupTitleAssignment(validGroup, validRole),
            GroupTitleRegionRuleReducer.resolveForRegion(decoded, "ahern"),
        )
    }

    @Test
    fun updateLimitsDiskMetricsAndReclaimBytesPrioritizeInactiveAccounts() {
        val root = tempFolder.newFolder("group_title_rules_caps")
        val store = GroupTitleRegionRuleStore(root)
        val oldScope = "agni_${"a".repeat(64)}"
        val activeScope = "aditi_${"b".repeat(64)}"

        fun largeSnapshot(prefix: String): GroupTitleRegionRulesSnapshot {
            var snap = GroupTitleRegionRulesSnapshot()
            repeat(120) { idx ->
                snap = GroupTitleRegionRuleReducer.assignRegion(
                    snap,
                    regionName = "${prefix}_region_$idx",
                    groupId = UUID.randomUUID(),
                    roleId = UUID.randomUUID(),
                )
            }
            return snap
        }

        store.save(oldScope, largeSnapshot("old"))
        val oldFile = store.fileForAccount(oldScope)!!
        assertTrue(oldFile.setLastModified(1_000L))

        store.save(activeScope, largeSnapshot("active"))
        val activeFile = store.fileForAccount(activeScope)!!
        assertTrue(activeFile.setLastModified(50_000L))

        val perGrid = store.perGridBytesOnDisk()
        assertTrue((perGrid["agni"] ?: 0L) > 0L)
        assertTrue((perGrid["aditi"] ?: 0L) > 0L)
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(perGrid.values.sum(), store.totalBytesOnDisk())
        assertTrue(store.totalBytesOnDisk() > GroupTitleRegionRuleStore.MIN_MAX_TOTAL_BYTES)

        // Tightening limits via updateLimits() evicts the oldest account directory immediately.
        store.updateLimits(maxTotalBytes = activeFile.length().coerceAtLeast(GroupTitleRegionRuleStore.MIN_MAX_TOTAL_BYTES))
        assertEquals(
            activeFile.length().coerceAtLeast(GroupTitleRegionRuleStore.MIN_MAX_TOTAL_BYTES),
            store.maxTotalBytes,
        )
        assertFalse(oldFile.exists())
        assertTrue(activeFile.exists())

        // ReclaimBytes prioritizes inactive scopes and falls back to active scope when needed.
        store.updateLimits(maxTotalBytes = GroupTitleRegionRuleStore.DEFAULT_MAX_TOTAL_BYTES)
        store.save(oldScope, largeSnapshot("old2"))
        assertTrue(store.fileForAccount(oldScope)!!.setLastModified(2_000L))

        val partial = store.reclaimBytes(bytesToFree = 1L, activeAccountScope = activeScope)
        assertTrue(partial.bytesFreed > 0L)
        assertFalse(store.fileForAccount(oldScope)!!.exists())
        assertTrue(activeFile.exists())

        val fallback = store.reclaimBytes(bytesToFree = activeFile.length(), activeAccountScope = activeScope)
        assertTrue(fallback.bytesFreed >= activeFile.length())
        assertEquals(0L, store.totalBytesOnDisk())
    }
}
