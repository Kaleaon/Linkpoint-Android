package app.linkpoint.viewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafReadGrantOwnershipTest {
    private val registry = SafReadGrantOwnership()
    private val uri = "content://synthetic.saf/tree/folder"
    private var grant: SafReadGrantOwnership.Grant? = null

    private fun take(): SafReadGrantOwnership.Acquisition = registry.ensureLslReadGrant(uri, { grant }) {
        grant = SafReadGrantOwnership.Grant(readable = true, writable = grant?.writable == true, persistedTime = 10)
    }

    private fun release(shared: Boolean = false) = registry.releaseLslIfExclusive(uri, { grant }, { shared }) { grant = null }

    @Test
    fun onlyNewUnchangedExclusiveGrantCanBeReleased() {
        assertEquals(SafReadGrantOwnership.Acquisition.NEW_EXCLUSIVE, take())
        assertTrue(grant!!.readable)
        assertEquals(SafReadGrantOwnership.Acquisition.EXISTING, take())
        release()
        assertNull(grant)
    }

    @Test
    fun oldGrantAndNewProcessCannotClaimExistingReadGrant() {
        grant = SafReadGrantOwnership.Grant(true, false, 5)
        assertEquals(SafReadGrantOwnership.Acquisition.EXISTING, take())
        release()
        assertEquals(5L, grant!!.persistedTime)

        grant = null
        assertEquals(SafReadGrantOwnership.Acquisition.NEW_EXCLUSIVE, take())
        SafReadGrantOwnership().releaseLslIfExclusive(uri, { grant }, { false }) { grant = null }
        assertTrue(grant!!.readable)
    }

    @Test
    fun laterOtherConsumerAndSettingsReferenceBothPreserveGrant() {
        assertEquals(SafReadGrantOwnership.Acquisition.NEW_EXCLUSIVE, take())
        registry.retainForOtherConsumer(uri)
        release()
        assertTrue(grant!!.readable)

        val other = SafReadGrantOwnership()
        grant = null
        assertEquals(
            SafReadGrantOwnership.Acquisition.NEW_EXCLUSIVE,
            other.ensureLslReadGrant(uri, { grant }) { grant = SafReadGrantOwnership.Grant(true, false, 10) },
        )
        other.releaseLslIfExclusive(uri, { grant }, { true }) { grant = null }
        assertTrue(grant!!.readable)
    }

    @Test
    fun existingWriteGrantOrExternalGrantIdentityChangeMustNotBeRevoked() {
        grant = SafReadGrantOwnership.Grant(false, true, 5)
        assertEquals(SafReadGrantOwnership.Acquisition.NEW_SHARED, take())
        release()
        assertTrue(grant!!.writable)

        grant = null
        assertEquals(SafReadGrantOwnership.Acquisition.NEW_EXCLUSIVE, take())
        grant = SafReadGrantOwnership.Grant(true, false, 20)
        release()
        assertEquals(20L, grant!!.persistedTime)
    }

    @Test
    fun unsuccessfulTakeDoesNotCreateOwnershipAndSharedBeforeTakeRemainsShared() {
        assertEquals(SafReadGrantOwnership.Acquisition.MISSING, registry.ensureLslReadGrant(uri, { grant }) {})
        release()
        assertNull(grant)
        registry.retainForOtherConsumer(uri)
        assertEquals(SafReadGrantOwnership.Acquisition.NEW_SHARED, take())
        release()
        assertFalse(grant!!.writable)
        assertTrue(grant!!.readable)
    }
}
