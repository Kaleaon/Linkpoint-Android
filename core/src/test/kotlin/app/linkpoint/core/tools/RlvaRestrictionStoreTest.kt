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
    fun exceptionCapableBehavioursRouteAllFourAliasesToExceptionsWithCrossAliasRelease() {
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
            "shownames",
            "shownametags",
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

            // Add with =add, clear with =y.
            store.apply(objectId, behaviour, option, "add")
            assertTrue("Expected exception for $behaviour:$option=add", store.hasException(behaviour, option))
            assertFalse("Expected $behaviour:$option=add not in restrictions", store.hasRestrictionExact(behaviour, option))
            val addEntries = store.activeEntries(emptyMap(), emptyMap(), nullUuid)
                .filter { it.behaviour == behaviour && it.option == option }
            assertEquals(1, addEntries.size)
            assertTrue(addEntries.single().isException)

            store.apply(objectId, behaviour, option, "y")
            assertFalse("Expected =y to clear =add exception for $behaviour:$option", store.hasException(behaviour, option))
            assertEquals("Expected zero entries after =add/=y for $behaviour:$option", 0, store.totalEntryCount)

            // Add with =n, clear with =rem.
            store.apply(objectId, behaviour, option, "n")
            assertTrue("Expected exception for $behaviour:$option=n", store.hasException(behaviour, option))
            assertFalse("Expected $behaviour:$option=n not in restrictions", store.hasRestrictionExact(behaviour, option))
            val nEntries = store.activeEntries(emptyMap(), emptyMap(), nullUuid)
                .filter { it.behaviour == behaviour && it.option == option }
            assertEquals(1, nEntries.size)
            assertTrue(nEntries.single().isException)

            store.apply(objectId, behaviour, option, "rem")
            assertFalse("Expected =rem to clear =n exception for $behaviour:$option", store.hasException(behaviour, option))
            assertEquals("Expected zero entries after =n/=rem for $behaviour:$option", 0, store.totalEntryCount)
        }
        assertEquals(0, store.totalEntryCount)
    }

    @Test
    fun parameterizedNExceptionsHonorAllEngineGatesWhileTouchThisAndEditObjStillBlock() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()
        val charlie = UUID.randomUUID()
        val allowedHud = UUID.randomUUID()
        val hudChild = UUID.randomUUID()
        val blockedHud = UUID.randomUUID()
        val allowedWorld = UUID.randomUUID()
        val otherWorld = UUID.randomUUID()
        val allowedSelfAttach = UUID.randomUUID()
        val allowedAnyAttach = UUID.randomUUID()
        val allowedOtherAttach = UUID.randomUUID()
        val otherAttach = UUID.randomUUID()
        val allowedEditObj = UUID.randomUUID()
        val otherEditObj = UUID.randomUUID()

        val _ = rlva.processCommand(
            collarId,
            "Collar",
            listOf(
                "sendim=n",
                "sendim:$alice=add",
                "sendim:$bob=n",
                "recvim=n",
                "recvim:$bob=n",
                "recvchat=n",
                "recvchat:$bob=n",
                "recvemote=n",
                "recvemote:$bob=n",
                "tplure=n",
                "tplure:$bob=n",
                "share=n",
                "share:$bob=n",
                "accepttp:$bob=n",
                "sendchannel=n",
                "sendchannel:42=n",
                "sendchannel_except:88=n",
                "touchhud=n",
                "touchhud:$allowedHud=n",
                "touchworld=n",
                "touchworld:$allowedWorld=n",
                "touchattachself=n",
                "touchattachself:$allowedSelfAttach=n",
                "touchattach=n",
                "touchattach:$allowedAnyAttach=n",
                "touchattachother=n",
                "touchattachother:$allowedOtherAttach=n",
                "edit=n",
                "edit:$allowedEditObj=n",
            ).joinToString(prefix = "@", separator = ","),
        )

        // canPerformExceptable gates (6 behaviors) honor both =add and =n exceptions.
        assertTrue(rlva.hasException("sendim", alice.toString()))
        assertTrue(rlva.canSendIm(alice))
        assertTrue(rlva.hasException("sendim", bob.toString()))
        assertTrue(rlva.canSendIm(bob))
        assertFalse(rlva.canSendIm(charlie))

        assertTrue(rlva.canReceiveIm(bob))
        assertFalse(rlva.canReceiveIm(charlie))
        assertTrue(rlva.canReceiveChat(bob))
        assertFalse(rlva.canReceiveChat(charlie))
        assertTrue(rlva.canReceiveEmote(bob))
        assertFalse(rlva.canReceiveEmote(charlie))
        assertTrue(rlva.canAcceptTeleportLure(bob))
        assertFalse(rlva.canAcceptTeleportLure(charlie))
        assertTrue(rlva.canShare(bob))
        assertFalse(rlva.canShare(charlie))
        assertTrue(rlva.canShareWithAnyResident())

        // accepttp and sendchannel / sendchannel_except honor parameterized =n exceptions.
        assertTrue(rlva.shouldAutoAcceptTeleportLure(bob))
        assertFalse(rlva.shouldAutoAcceptTeleportLure(charlie))
        assertTrue(rlva.canSendChannel(42))
        assertTrue(rlva.canSendChannel(88))
        assertFalse(rlva.canSendChannel(99))

        // touchhud (both overloads) and touch/edit gates honor parameterized =n exceptions.
        assertTrue(rlva.canTouchHud(allowedHud))
        assertTrue(rlva.canTouchHud(hudChild, allowedHud))
        assertFalse(rlva.canTouchHud(blockedHud))
        assertFalse(rlva.canTouchHud(hudChild, blockedHud))
        assertTrue(rlva.canTouchWorld(allowedWorld))
        assertFalse(rlva.canTouchWorld(otherWorld))
        assertTrue(rlva.canTouchAttachSelf(allowedSelfAttach))
        assertTrue(rlva.canTouchAttachSelf(allowedAnyAttach))
        assertFalse(rlva.canTouchAttachSelf(otherAttach))
        assertTrue(rlva.canTouchAttachOther(allowedOtherAttach))
        assertTrue(rlva.canTouchAttachOther(allowedAnyAttach))
        assertFalse(rlva.canTouchAttachOther(otherAttach))
        assertTrue(rlva.hasException("edit", allowedEditObj.toString()))
        assertTrue(rlva.canEditObject(allowedEditObj))
        assertFalse(rlva.canEditObject(otherEditObj))

        // Cross-alias release (=y for =add, =rem for =n) revokes exceptions cleanly.
        val _ = rlva.processCommand(
            collarId,
            "Collar",
            "@sendim:$alice=y,sendim:$bob=rem,accepttp:$bob=rem,sendchannel:42=rem,touchhud:$allowedHud=rem,edit:$allowedEditObj=rem",
        )
        assertFalse(rlva.canSendIm(alice))
        assertFalse(rlva.canSendIm(bob))
        assertFalse(rlva.shouldAutoAcceptTeleportLure(bob))
        assertFalse(rlva.canSendChannel(42))
        assertFalse(rlva.canTouchHud(allowedHud))
        assertFalse(rlva.canEditObject(allowedEditObj))

        // Non-exception per-object blocks (@touchthis:<uuid>=n, @editobj:<uuid>=n) remain enforced.
        rlva.clearAll()
        val _ = rlva.processCommand(collarId, "Collar", "@touchthis:$allowedWorld=n,editobj:$allowedEditObj=n")
        assertFalse(rlva.canTouchWorld(allowedWorld))
        assertTrue(rlva.canTouchWorld(otherWorld))
        assertFalse(rlva.canEditObject(allowedEditObj))
        assertTrue(rlva.canEditObject(otherEditObj))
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
