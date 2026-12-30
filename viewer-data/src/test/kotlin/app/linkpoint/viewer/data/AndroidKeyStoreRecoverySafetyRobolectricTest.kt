package app.linkpoint.viewer.data

import android.security.keystore.KeyPermanentlyInvalidatedException
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AndroidKeyStoreRecoverySafetyRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun explicitPermanentInvalidationFencesOtherManagersAndPreservesOldEnvelopeBytes() {
        val backend = FakeKeyStoreKeyBackend()
        val alias = OfflineOutboxStore.DEFAULT_KEY_ALIAS
        val root = File(tempFolder.root, "outbox")
        val priorManager = AndroidKeyStoreKeyManager(alias = alias, backend = backend)
        val oldKey = priorManager.getOrCreateKey().key
        val initialStore = OfflineOutboxStore(rootDir = root, alias = alias, keyBackend = backend)
        val oldScope = "agni_original"
        assertTrue(initialStore.enqueueNotecardDraft(oldScope, "Original", "", "Original draft") is OfflineOutboxResult.Ok)
        val file = File(File(root, OfflineOutboxStore.sanitizeScope(oldScope)), "outbox.enc")
        val oldBytes = file.readBytes()

        // Only an explicit platform invalidation authorizes replacing this alias.
        backend.loadFailure = {
            backend.loadFailure = null
            KeyPermanentlyInvalidatedException()
        }
        val recovered = OfflineOutboxStore(rootDir = root, alias = alias, keyBackend = backend)
        assertEquals(OfflineOutboxLoadResult.EncryptionUnavailable, recovered.loadItemsResult(oldScope))
        assertEquals(listOf(alias), backend.deletedAliases)
        assertEquals(2, backend.generateCalls.get())
        assertTrue(file.readBytes().contentEquals(oldBytes))

        // A stale handle from a second manager can neither reset nor publish after the reset.
        assertNull(priorManager.resetAndRegenerateKey(oldKey))
        assertNull(priorManager.withCurrentKey(oldKey) { "must not publish" })
        assertEquals(listOf(alias), backend.deletedAliases)
        assertTrue(recovered.enqueueNotecardDraft(oldScope, "Replacement", "", "Must not overwrite") is OfflineOutboxResult.Error)
        assertTrue(file.readBytes().contentEquals(oldBytes))

        // The regenerated key may be used only for fresh storage, not overwriting an unreadable envelope.
        val freshScope = "agni_fresh"
        assertTrue(recovered.enqueueNotecardDraft(freshScope, "Fresh", "", "Fresh draft") is OfflineOutboxResult.Ok)
        assertEquals(1, recovered.loadItems(freshScope).size)
        assertFalse(file.readBytes().contentEquals(ByteArray(0)))
    }
}
