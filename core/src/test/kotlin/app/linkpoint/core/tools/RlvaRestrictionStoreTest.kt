package app.linkpoint.core.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class RlvaRestrictionStoreTest {

    @Test
    fun parameterizedAddOnNonExceptionBehavioursEnforcesRestrictions() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()

        val _ = rlva.processCommand(
            collarId,
            "Collar",
            "@fartouch:1.5=add,camdistmax:0=add,remattach:chest=add,sittp:2.0=add",
        )

        assertEquals(1.5f, rlva.maxTouchDistanceMeters() ?: -1f, 1e-4f)
        assertEquals(0f, rlva.maxCameraDistanceMeters() ?: -1f, 1e-4f)
        assertTrue(rlva.isRestricted("remattach", "chest"))
        assertEquals(2.0f, rlva.maxSitDistanceMeters() ?: -1f, 1e-4f)

        val entries = rlva.activeRestrictions()
        assertEquals(4, entries.size)
        assertTrue(
            "Parameterized non-exception =add rules must be stored as restrictions, not exceptions",
            entries.none { it.isException },
        )
    }

    @Test
    fun crossAliasReleaseBetweenNRemAndAddYClearsNonExceptionRestrictions() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()

        // Apply with =n, release with =rem.
        val _ = rlva.processCommand(collarId, "Collar", "@camdistmax:0=n,remattach:chest=n")
        assertEquals(0f, rlva.maxCameraDistanceMeters() ?: -1f, 1e-4f)
        assertTrue(rlva.isRestricted("remattach", "chest"))

        val _ = rlva.processCommand(collarId, "Collar", "@camdistmax:0=rem,remattach:chest=rem")
        assertNull(rlva.maxCameraDistanceMeters())
        assertFalse(rlva.isRestricted("remattach", "chest"))
        assertEquals(0, rlva.activeCount)

        // Apply with =add, release with =y.
        val _ = rlva.processCommand(collarId, "Collar", "@fartouch:1.5=add,sittp:2.0=add")
        assertEquals(1.5f, rlva.maxTouchDistanceMeters() ?: -1f, 1e-4f)
        assertEquals(2.0f, rlva.maxSitDistanceMeters() ?: -1f, 1e-4f)

        val _ = rlva.processCommand(collarId, "Collar", "@fartouch:1.5=y,sittp:2.0=y")
        assertNull(rlva.maxTouchDistanceMeters())
        assertNull(rlva.maxSitDistanceMeters())
        assertEquals(0, rlva.activeCount)
    }

    @Test
    fun exceptionCapableBehavioursRouteParameterizedAddRemToExceptionsAndIsolateTargetedN() {
        val store = RlvaRestrictionStore()
        val objectId = UUID.randomUUID()
        val targetUuid = UUID.randomUUID().toString()
        val nullUuid = UUID(0L, 0L)

        val expectedBehaviours = setOf(
            "accepttp",
            "accepttprequest",
            "tplure",
            "tprequest",
            "sendchannel",
            "sendchannel_except",
            "recvchat",
            "recvemote",
            "sendim",
            "recvim",
            "startim",
            "share",
            "touchhud",
            "touchworld",
            "touchattachself",
            "touchattach",
            "touchattachother",
            "edit",
            "editworld",
            "editattach",
        )
        assertEquals(expectedBehaviours, RlvaRestrictionStore.EXCEPTION_CAPABLE_BEHAVIOURS)

        for (behaviour in expectedBehaviours) {
            val option = if (behaviour.startsWith("sendchannel")) "42" else targetUuid
            store.apply(objectId, behaviour, option, "add")
            assertTrue("Expected exception for $behaviour:$option=add", store.hasException(behaviour, option))
            assertFalse("Expected $behaviour:$option=add not in restrictions", store.hasRestrictionExact(behaviour, option))

            // Targeted =n stays isolated in restrictionsByObject.
            store.apply(objectId, behaviour, option, "n")
            assertTrue("Expected targeted restriction for $behaviour:$option=n", store.hasRestrictionExact(behaviour, option))

            val entries = store.activeEntries(emptyMap(), emptyMap(), nullUuid)
                .filter { it.behaviour == behaviour && it.option == option }
            assertEquals(2, entries.size)
            assertTrue(entries.any { it.isException })
            assertTrue(entries.any { !it.isException })

            // =rem removes only the exception, leaving targeted =n intact.
            store.apply(objectId, behaviour, option, "rem")
            assertFalse("Expected =rem to clear exception for $behaviour:$option", store.hasException(behaviour, option))
            assertTrue("Expected targeted =n to remain after =rem for $behaviour:$option", store.hasRestrictionExact(behaviour, option))

            // =y removes the targeted =n restriction.
            store.apply(objectId, behaviour, option, "y")
            assertFalse("Expected =y to clear targeted =n for $behaviour:$option", store.hasRestrictionExact(behaviour, option))
        }
        assertEquals(0, store.totalEntryCount)
    }

    @Test
    fun editAndSendImExceptionsStillWorkEndToEndWhileTargetedNBlocksTarget() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()
        val allowedObj = UUID.randomUUID()
        val otherObj = UUID.randomUUID()

        val _ = rlva.processCommand(
            collarId,
            "Collar",
            "@sendim=n,sendim:$alice=add,sendim:$bob=n,edit=n,edit:$allowedObj=add",
        )

        assertTrue(rlva.hasException("sendim", alice.toString()))
        assertTrue(rlva.canSendIm(alice))
        assertFalse(rlva.hasException("sendim", bob.toString()))
        assertFalse(rlva.canSendIm(bob))
        assertTrue(rlva.hasException("edit", allowedObj.toString()))
        assertTrue(rlva.canEditObject(allowedObj))
        assertFalse(rlva.canEditObject(otherObj))
    }

    @Test
    fun concurrentApplyAndRemoveMatchingNeverDropsActiveLocks() {
        val store = RlvaRestrictionStore()
        val objectId = UUID.randomUUID()
        val iterations = 4_000
        val startLatch = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        val executor = Executors.newFixedThreadPool(3)

        try {
            val workerA = executor.submit {
                try {
                    assertTrue(startLatch.await(5_000, TimeUnit.MILLISECONDS))
                    for (i in 0 until iterations) {
                        val keyOption = "a$i"
                        store.apply(objectId, "camdistmax", keyOption, "add")
                        if (!store.hasRestrictionExact("camdistmax", keyOption)) {
                            throw AssertionError("Dropped active lock camdistmax:$keyOption immediately after add")
                        }
                        store.apply(objectId, "camdistmax", keyOption, "rem")
                    }
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                }
            }
            val workerB = executor.submit {
                try {
                    assertTrue(startLatch.await(5_000, TimeUnit.MILLISECONDS))
                    for (i in 0 until iterations) {
                        val keyOption = "b$i"
                        store.apply(objectId, "fartouch", keyOption, "n")
                        if (!store.hasRestrictionExact("fartouch", keyOption)) {
                            throw AssertionError("Dropped active lock fartouch:$keyOption immediately after add")
                        }
                        store.clearMatching(objectId) { it == "fartouch:$keyOption" }
                    }
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                }
            }
            val workerC = executor.submit {
                try {
                    assertTrue(startLatch.await(5_000, TimeUnit.MILLISECONDS))
                    for (i in 0 until iterations) {
                        val keyOption = "c$i"
                        store.apply(objectId, "remattach", keyOption, "add")
                        if (!store.hasRestrictionExact("remattach", keyOption)) {
                            throw AssertionError("Dropped active lock remattach:$keyOption immediately after add")
                        }
                        store.apply(objectId, "remattach", keyOption, "y")
                    }
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                }
            }

            startLatch.countDown()
            val _ = workerA.get(15, TimeUnit.SECONDS)
            val _ = workerB.get(15, TimeUnit.SECONDS)
            val _ = workerC.get(15, TimeUnit.SECONDS)

            failure.get()?.let { throw it }
            assertEquals(0, store.totalEntryCount)
            assertTrue(store.isRestrictionsEmpty())
        } finally {
            val _ = executor.shutdownNow()
        }
    }
}
