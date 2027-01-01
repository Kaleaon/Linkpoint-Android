package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FlatAccountJsonStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun blankScopeReturnsDefaultsFalseAndZeroedEpochs() {
        val root = tempFolder.newFolder("flat_store_blank")
        val store = FlatAccountJsonStore(
            rootDir = root,
            fileName = "state.json",
            maxTotalBytes = 1024L,
            defaultValue = { "default" },
            encode = { it },
            decode = { it },
        )

        assertEquals("default", store.load("   "))
        assertFalse(store.save("   ", "payload"))
        assertFalse(store.clearAccount("   "))
        assertEquals(FlatAccountJsonStore.WriteEpoch(0L, 0L, 0L, 0L), store.currentWriteEpoch("   "))
        assertEquals(FlatAccountJsonStore.WriteEpoch(0L, 0L, 0L, 0L), store.reserveWriteEpoch("   "))
        assertEquals(0, store.clearGrid("   "))
    }

    @Test
    fun encodeFailureReturnsFalseWithoutCreatingAccountDirectory() {
        val root = tempFolder.newFolder("flat_store_encode_fail")
        val store = FlatAccountJsonStore<String>(
            rootDir = root,
            fileName = "state.json",
            maxTotalBytes = 1024L,
            defaultValue = { "default" },
            encode = { throw IllegalStateException("encode boom") },
            decode = { it },
        )
        val scope = "agni_alice"

        assertFalse(store.save(scope, "payload"))
        assertFalse(store.accountDirectory(scope).exists())
        assertEquals("default", store.load(scope))
    }

    @Test
    fun byteCapEvictionBumpsClearEpochAndRejectsStaleWrites() {
        val root = tempFolder.newFolder("flat_store_eviction_epoch")
        val payload = "x".repeat(256)
        val scopeA = "agni_0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val scopeB = "osgrid_fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
        val store = FlatAccountJsonStore(
            rootDir = root,
            fileName = "state.json",
            maxTotalBytes = 4096L,
            defaultValue = { "" },
            encode = { it },
            decode = { it },
        )

        val epochA = store.reserveWriteEpoch(scopeA)
        assertTrue(store.save(scopeA, payload, expectedEpoch = epochA))
        assertTrue(store.dataFile(scopeA).setLastModified(1_000L))
        assertTrue(store.save(scopeB, payload))
        assertTrue(store.dataFile(scopeB).setLastModified(2_000L))

        val singleSize = store.dataFile(scopeB).length()
        store.updateLimits(singleSize)

        assertFalse(store.accountDirectory(scopeA).exists())
        assertTrue(store.currentWriteEpoch(scopeA).accountEpoch > epochA.accountEpoch)
        assertFalse(store.save(scopeA, payload, expectedEpoch = epochA))
        assertFalse(store.accountDirectory(scopeA).exists())
    }
}
