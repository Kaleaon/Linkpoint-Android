package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.MerchantReplyTemplateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MerchantReplyTemplateControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var store: MerchantReplyTemplateStore
    private lateinit var controller: MerchantReplyTemplateController

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        store = MerchantReplyTemplateStore(tempFolder.newFolder("merchant_tpl_ctrl"))
        controller = MerchantReplyTemplateController(
            store = store,
            scope = scope,
            ioDispatcher = Dispatchers.Unconfined,
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun crudReorderAndAccountIsolationPersistAcrossRebind() = runBlocking {
        controller.bindAccount("agni_merchant_a")
        controller.onPanelOpened()

        assertTrue(controller.upsertTemplate(id = null, label = "Redelivery", body = "Redelivering {item} for {buyer}."))
        assertTrue(controller.upsertTemplate(id = null, label = "Unpack", body = "Please add {item} to unpack."))
        controller.awaitPendingOperationsForTesting()

        val initial = controller.templates.value
        assertEquals(2, initial.size)
        val firstId = initial[0].id
        val secondId = initial[1].id

        // Edit first template
        assertTrue(controller.upsertTemplate(id = firstId, label = "Redelivery v2", body = "Sent {item} ({amount})."))
        assertEquals("Redelivery v2", controller.templates.value[0].label)

        // Move second template up
        assertTrue(controller.moveTemplate(secondId, -1))
        assertEquals(listOf(secondId, firstId), controller.templates.value.map { it.id })

        // Switch to another account on another grid -> completely isolated
        controller.bindAccount("osgrid_merchant_b")
        controller.awaitPendingOperationsForTesting()
        assertTrue(controller.templates.value.isEmpty())
        assertTrue(controller.upsertTemplate(id = null, label = "OSGrid", body = "Hello {buyer}"))
        controller.awaitPendingOperationsForTesting()
        assertEquals(1, controller.templates.value.size)

        // Switch back to merchant A -> persisted edits & order restored
        controller.bindAccount("agni_merchant_a")
        controller.awaitPendingOperationsForTesting()
        assertEquals(listOf("Unpack", "Redelivery v2"), controller.templates.value.map { it.label })

        // Delete template
        assertTrue(controller.deleteTemplate(firstId))
        controller.awaitPendingOperationsForTesting()
        assertEquals(listOf("Unpack"), controller.templates.value.map { it.label })

        controller.onPanelClosed()
    }

    @Test
    fun clearAccountClearGridAndAggressiveTrimBehaveSafely() = runBlocking {
        controller.bindAccount("agni_seller1")
        assertTrue(controller.upsertTemplate(id = "t1", label = "Thanks", body = "Thanks {buyer}!"))
        controller.awaitPendingOperationsForTesting()

        // Aggressive memory trim evicts in-memory cache when panel is closed, then re-hydrates on open
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertTrue(controller.templates.value.isEmpty())
        controller.onPanelOpened()
        controller.awaitPendingOperationsForTesting()
        assertEquals(1, controller.templates.value.size)
        controller.onPanelClosed()

        // Clear account deletes persisted data and clears flow
        controller.clearAccount("agni_seller1")
        assertTrue(controller.templates.value.isEmpty())
        assertTrue(store.load("agni_seller1").isEmpty())

        // Clear grid wipes only matching grid
        controller.bindAccount("agni_seller2")
        assertTrue(controller.upsertTemplate(id = "t2", label = "Agni", body = "Agni body"))
        controller.bindAccount("osgrid_seller3")
        assertTrue(controller.upsertTemplate(id = "t3", label = "OS", body = "OS body"))
        controller.awaitPendingOperationsForTesting()

        controller.clearGrid("agni")
        assertTrue(store.load("agni_seller2").isEmpty())
        assertEquals(1, store.load("osgrid_seller3").size)

        // Blank inputs rejected
        assertFalse(controller.upsertTemplate(id = null, label = "  ", body = "Valid"))
        assertFalse(controller.upsertTemplate(id = null, label = "Valid", body = "  "))
        assertFalse(controller.moveTemplate("t3", 0))
    }
}
