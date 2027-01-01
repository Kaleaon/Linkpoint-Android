package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MerchantReplyTemplateStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun codecRoundTripPreservesOrderAndSanitizesEntries() {
        val input = listOf(
            MerchantReplyTemplate(
                id = "t1",
                label = "Redelivery Sent",
                body = "Hi {buyer}, I just redelivered {item} (paid {amount}).",
            ),
            MerchantReplyTemplate(
                id = "t2",
                label = "Unpack Help",
                body = "Please rez or add {item} to unpack it.",
            ),
        )

        val encoded = MerchantReplyTemplateCodec.encode(input)
        val decoded = MerchantReplyTemplateCodec.decode(encoded)

        assertEquals(input, decoded)
    }

    @Test
    fun codecFailsClosedOnMalformedOrUnsupportedSchema() {
        assertNull(MerchantReplyTemplateCodec.decode("not json"))
        assertNull(MerchantReplyTemplateCodec.decode("[]"))
        assertNull(MerchantReplyTemplateCodec.decode("""{"templates": []}"""))
        assertNull(MerchantReplyTemplateCodec.decode("""{"schemaVersion": 99, "templates": []}"""))
    }

    @Test
    fun sanitizeDropsBlankAndDuplicateIdsAndCapsCount() {
        val raw = buildList {
            add(MerchantReplyTemplate("  ", "Blank Id", "Body"))
            add(MerchantReplyTemplate("dup", "First", "First body"))
            add(MerchantReplyTemplate("dup", "Duplicate", "Duplicate body"))
            add(MerchantReplyTemplate("blank_body", "Label", "   "))
            for (i in 1..30) {
                add(MerchantReplyTemplate("id_$i", "Label $i", "Body $i"))
            }
        }

        val sanitized = MerchantReplyTemplate.sanitizeList(raw)

        assertEquals(MerchantReplyTemplate.MAX_TEMPLATES, sanitized.size)
        assertEquals("dup", sanitized.first().id)
        assertEquals("First", sanitized.first().label)
    }

    @Test
    fun storeIsolatesAccountsAndGridsAndSupportsClear() {
        val store = MerchantReplyTemplateStore(tempFolder.newFolder("merchant_templates"))
        val agniAlice = "agni_alice123"
        val agniBob = "agni_bob456"
        val osGridCarol = "osgrid_carol789"

        val aliceTemplates = listOf(MerchantReplyTemplate("a1", "Thanks", "Thank you {buyer}!"))
        val bobTemplates = listOf(MerchantReplyTemplate("b1", "Redeliver", "Redelivering {item}."))
        val carolTemplates = listOf(MerchantReplyTemplate("c1", "OpenSim", "Paid {amount}."))

        assertTrue(store.save(agniAlice, aliceTemplates))
        assertTrue(store.save(agniBob, bobTemplates))
        assertTrue(store.save(osGridCarol, carolTemplates))

        assertEquals(aliceTemplates, store.load(agniAlice))
        assertEquals(bobTemplates, store.load(agniBob))
        assertEquals(carolTemplates, store.load(osGridCarol))

        assertTrue(store.clearAccount(agniAlice))
        assertTrue(store.load(agniAlice).isEmpty())
        assertEquals(bobTemplates, store.load(agniBob))

        assertEquals(1, store.clearGrid("agni"))
        assertTrue(store.load(agniBob).isEmpty())
        assertEquals(carolTemplates, store.load(osGridCarol))

        assertFalse(store.save("   ", aliceTemplates))
        assertTrue(store.load("   ").isEmpty())
    }

    @Test
    fun loadFailsClosedToEmptyListOnCorruptFile() {
        val root = tempFolder.newFolder("merchant_templates_corrupt")
        val store = MerchantReplyTemplateStore(root)
        val scope = "agni_merchant"
        val target = store.templatesFile(scope)
        assertTrue(target.parentFile!!.mkdirs())
        target.writeText("{corrupt json", Charsets.UTF_8)

        assertTrue(store.load(scope).isEmpty())
    }

    @Test
    fun supersededOrStaleWriteEpochsAreRejectedWithoutRecreatingClearedDir() {
        val store = MerchantReplyTemplateStore(tempFolder.newFolder("merchant_templates_epochs"))
        val scope = "agni_merchant_epoch"
        val listA = listOf(MerchantReplyTemplate("a", "A", "Body A"))
        val listB = listOf(MerchantReplyTemplate("b", "B", "Body B"))

        val epochA = store.reserveWriteEpoch(scope)
        val epochB = store.reserveWriteEpoch(scope)

        assertTrue(store.save(scope, listB, expectedEpoch = epochB))
        assertFalse(store.save(scope, listA, expectedEpoch = epochA))
        assertEquals(listB, store.load(scope))

        assertTrue(store.clearAccount(scope))
        assertFalse(store.accountDirectory(scope).exists())
        assertFalse(store.save(scope, listB, expectedEpoch = epochB))
        assertFalse(store.accountDirectory(scope).exists())

        val fresh = store.reserveWriteEpoch(scope)
        assertTrue(store.save(scope, listA, expectedEpoch = fresh))
        assertEquals(listA, store.load(scope))
    }

    @Test
    fun diskUsageAndReclaimBytesWorkAcrossGrids() {
        val store = MerchantReplyTemplateStore(tempFolder.newFolder("merchant_templates_reclaim"))
        val hashA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val hashB = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
        val agniScope = "agni_$hashA"
        val osScope = "osgrid_$hashB"
        assertTrue(store.save(agniScope, listOf(MerchantReplyTemplate("1", "L1", "Body 1"))))
        assertTrue(store.save(osScope, listOf(MerchantReplyTemplate("2", "L2", "Body 2"))))

        assertTrue(store.totalBytesOnDisk() > 0L)
        assertTrue(store.perGridBytesOnDisk().containsKey("agni"))
        assertTrue(store.perGridBytesOnDisk().containsKey("osgrid"))

        val result = store.reclaimBytes(bytesToFree = 1L, activeAccountScope = agniScope)
        assertTrue(result.bytesFreed > 0L)
        assertEquals(1, store.load(agniScope).size)
        assertTrue(store.load(osScope).isEmpty())

        val clearedAll = store.clearAllGrids()
        assertEquals(1, clearedAll)
        assertEquals(0L, store.totalBytesOnDisk())
        assertFalse(File(store.accountDirectory(agniScope), "merchant_reply_templates.json").exists())
    }

    @Test
    fun updateLimitsEnforcesNewCapImmediately() {
        val store = MerchantReplyTemplateStore(tempFolder.newFolder("merchant_templates_limits"))
        val scopeA = "agni_0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val scopeB = "osgrid_fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
        val payload = listOf(MerchantReplyTemplate("1", "Label", "Body ".repeat(80)))

        assertTrue(store.save(scopeA, payload))
        assertTrue(store.templatesFile(scopeA).setLastModified(1_000L))
        assertTrue(store.save(scopeB, payload))
        assertTrue(store.templatesFile(scopeB).setLastModified(2_000L))

        val singleAccountBytes = store.templatesFile(scopeB).length()
        assertTrue(store.totalBytesOnDisk() > singleAccountBytes)

        store.updateLimits(maxTotalBytes = singleAccountBytes)

        assertEquals(singleAccountBytes, store.maxTotalBytes)
        assertTrue(store.totalBytesOnDisk() <= singleAccountBytes)
        assertTrue("Oldest account should be evicted on tighter cap", store.load(scopeA).isEmpty())
        assertEquals(1, store.load(scopeB).size)
    }
}
