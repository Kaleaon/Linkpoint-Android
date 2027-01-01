package app.linkpoint.core.scene

import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RezzedPrimCorrelatorTest {
    private val selfId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherId = UUID.fromString("22222222-2222-2222-2222-222222222222")

    private class FakePrimRezSession(
        override val selfId: UUID? = UUID.fromString("11111111-1111-1111-1111-111111111111"),
    ) : PrimRezSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val scene = SceneStore()
        override val objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())

        val sentAddFlags = ArrayList<Long>()
        val sentFoliageCalls = ArrayList<Triple<Int, Int?, Long>>()
        val inspectedLocalIds = ArrayList<Long>()
        val deselectedLocalIds = ArrayList<Long>()
        var rezTarget: Vec3? = Vec3(130f, 128f, 25f)
        var onInspectObject: ((Long) -> Unit)? = null

        override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? {
            sentAddFlags += addFlags
            return rezTarget
        }

        override fun rezFoliage(pcode: Int, speciesId: Int?, addFlags: Long): Vec3? {
            sentFoliageCalls += Triple(pcode, speciesId, addFlags)
            return rezTarget
        }

        override fun inspectObject(localId: Long) {
            inspectedLocalIds += localId
            onInspectObject?.invoke(localId)
        }

        override fun deselectObject(localId: Long) {
            deselectedLocalIds += localId
        }

        fun emitSimObject(
            localId: Long,
            fullId: UUID = UUID(0x1234, localId),
            parent: Long = 0L,
            pcode: Int = PCode.PRIM,
            state: Int = 0,
            treeSpecies: Int? = null,
            updateFlags: Long = SimObject.FLAGS_CREATE_SELECTED,
            position: Vec3 = Vec3(130f, 128f, 25f),
            params: PrimParams = PrimParams(),
        ) {
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            localId = localId,
                            fullId = fullId,
                            parent = parent,
                            pcode = pcode,
                            state = state,
                            updateFlags = updateFlags,
                            position = position,
                            params = params,
                            treeSpecies = treeSpecies,
                        ),
                    ),
                ),
            )
        }

        fun emitOwnerProperty(fullId: UUID, ownerId: UUID) {
            objectProperties.value = objectProperties.value + (
                fullId to ObjectPropertiesInfo(
                    objectId = fullId,
                    ownerId = ownerId,
                )
                )
        }
    }

    @Test
    fun `create-selected root prim near target matches immediately without inspect and requests deselect`() = runTest {
        val session = FakePrimRezSession(selfId = selfId)
        val correlator = RezzedPrimCorrelator(session, rezObjectTimeoutMs = 5_000L)
        val target = correlator.rezPrim(PrimPreset.BOX)
        assertNotNull(target)
        assertEquals(listOf(SimObject.FLAGS_CREATE_SELECTED), session.sentAddFlags)

        // Emit two create-selected prims: farther and closer; closest should win.
        session.emitSimObject(
            localId = 1001L,
            updateFlags = SimObject.FLAGS_CREATE_SELECTED,
            position = Vec3(target!!.x + 3.0f, target.y, target.z),
        )
        session.emitSimObject(
            localId = 1002L,
            updateFlags = SimObject.FLAGS_CREATE_SELECTED,
            position = Vec3(target.x + 0.5f, target.y, target.z),
        )

        val matched = correlator.awaitNextRezzedPrim(
            knownLocalIds = emptySet(),
            rezTarget = target,
            preset = PrimPreset.BOX,
        )
        assertEquals(MatchedRezzedPrim(localId = 1002L, needsDeselect = true), matched)
        assertTrue(session.inspectedLocalIds.isEmpty())

        correlator.deselectIfNeeded(matched!!)
        assertEquals(listOf(1002L), session.deselectedLocalIds)
    }

    @Test
    fun `rejects child prims attachments out-of-radius known IDs and foreign owners amid concurrent noise`() = runTest {
        val session = FakePrimRezSession(selfId = selfId)
        val target = Vec3(130f, 128f, 25f)
        session.rezTarget = target
        val correlator = RezzedPrimCorrelator(session, rezObjectTimeoutMs = 5_000L)

        val knownId = 2000L
        val foreignId = 2001L
        val foreignFullId = UUID(0x5555, foreignId)
        val childId = 2002L
        val attachmentId = 2003L
        val distantId = 2004L
        val realId = 2005L

        session.emitSimObject(localId = knownId, updateFlags = SimObject.FLAGS_CREATE_SELECTED, position = target)
        session.emitSimObject(localId = foreignId, fullId = foreignFullId, updateFlags = SimObject.FLAGS_CREATE_SELECTED, position = target)
        session.emitOwnerProperty(foreignFullId, otherId)
        session.emitSimObject(localId = childId, parent = 999L, updateFlags = SimObject.FLAGS_CREATE_SELECTED, position = target)
        session.emitSimObject(localId = attachmentId, state = 0x10, updateFlags = SimObject.FLAGS_CREATE_SELECTED, position = target)
        session.emitSimObject(
            localId = distantId,
            updateFlags = SimObject.FLAGS_CREATE_SELECTED,
            position = Vec3(target.x + 25f, target.y, target.z),
        )

        var matched: MatchedRezzedPrim? = null
        val job = launch {
            matched = correlator.awaitNextRezzedPrim(
                knownLocalIds = setOf(knownId),
                rezTarget = target,
                preset = PrimPreset.BOX,
            )
        }
        testScheduler.runCurrent()
        assertFalse(job.isCompleted)

        // Emit the user's real prim after all noise has already arrived.
        session.emitSimObject(
            localId = realId,
            updateFlags = SimObject.FLAGS_CREATE_SELECTED,
            position = Vec3(target.x + 1.0f, target.y, target.z),
        )
        job.join()

        assertEquals(MatchedRezzedPrim(localId = realId, needsDeselect = true), matched)
    }

    @Test
    fun `unknown-owner fallback inspects nearby root prims once and requires selfId and shape curve match`() = runTest {
        val session = FakePrimRezSession(selfId = selfId)
        val target = Vec3(130f, 128f, 25f)
        val correlator = RezzedPrimCorrelator(session, rezObjectTimeoutMs = 5_000L)

        val foreignCylinderId = 3001L
        val foreignCylinderFullId = UUID(0x6666, foreignCylinderId)
        val selfBoxId = 3002L
        val selfBoxFullId = UUID(0x6666, selfBoxId)
        val selfCylinderId = 3003L
        val selfCylinderFullId = UUID(0x6666, selfCylinderId)

        val allInspected = CompletableDeferred<Unit>()
        session.onInspectObject = { localId ->
            if (localId == foreignCylinderId) {
                session.emitOwnerProperty(foreignCylinderFullId, otherId)
            } else if (localId == selfBoxId) {
                session.emitOwnerProperty(selfBoxFullId, selfId)
            }
            if (
                foreignCylinderId in session.inspectedLocalIds &&
                selfBoxId in session.inspectedLocalIds &&
                selfCylinderId in session.inspectedLocalIds
            ) {
                val _ = allInspected.complete(Unit)
            }
        }

        // Simulator cleared FLAGS_CREATE_SELECTED on all nearby root prims.
        session.emitSimObject(
            localId = foreignCylinderId,
            fullId = foreignCylinderFullId,
            updateFlags = 0L,
            position = target,
            params = PrimParams(pathCurve = PrimPreset.CYLINDER.pathCurve, profileCurve = PrimPreset.CYLINDER.profileCurve),
        )
        session.emitSimObject(
            localId = selfBoxId,
            fullId = selfBoxFullId,
            updateFlags = 0L,
            position = target,
            params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
        )
        session.emitSimObject(
            localId = selfCylinderId,
            fullId = selfCylinderFullId,
            updateFlags = 0L,
            position = Vec3(target.x + 1.0f, target.y, target.z),
            params = PrimParams(pathCurve = PrimPreset.CYLINDER.pathCurve, profileCurve = PrimPreset.CYLINDER.profileCurve),
        )

        var matched: MatchedRezzedPrim? = null
        val job = launch {
            matched = correlator.awaitNextRezzedPrim(
                knownLocalIds = emptySet(),
                rezTarget = target,
                preset = PrimPreset.CYLINDER,
            )
        }

        allInspected.await()
        assertFalse(job.isCompleted)
        assertEquals(3, session.inspectedLocalIds.size)
        assertEquals(setOf(foreignCylinderId, selfBoxId, selfCylinderId), session.inspectedLocalIds.toSet())

        // Confirm ownership via SceneStore.applyObjectOwner.
        session.scene.applyObjectOwner(selfCylinderFullId, selfId)
        job.join()

        assertEquals(MatchedRezzedPrim(localId = selfCylinderId, needsDeselect = true), matched)
        correlator.deselectIfNeeded(matched!!)
        assertEquals(listOf(selfCylinderId), session.deselectedLocalIds)
    }

    @Test
    fun `returns null on timeout when only unowned or foreign prims exist`() = runTest {
        val session = FakePrimRezSession(selfId = selfId)
        val target = Vec3(130f, 128f, 25f)
        val correlator = RezzedPrimCorrelator(session, rezObjectTimeoutMs = 50L)

        val unownedId = 4001L
        val foreignId = 4002L
        val foreignFullId = UUID(0x7777, foreignId)

        session.emitSimObject(
            localId = unownedId,
            updateFlags = 0L,
            position = target,
            params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
        )
        session.emitSimObject(
            localId = foreignId,
            fullId = foreignFullId,
            updateFlags = 0L,
            position = target,
            params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
        )
        session.emitOwnerProperty(foreignFullId, otherId)

        val matched = correlator.awaitNextRezzedPrim(
            knownLocalIds = emptySet(),
            rezTarget = target,
            preset = PrimPreset.BOX,
        )
        assertNull(matched)
        assertEquals(listOf(unownedId), session.inspectedLocalIds)
        assertTrue(session.deselectedLocalIds.isEmpty())
    }

    @Test
    fun `stops immediately and returns null on disconnect`() = runTest {
        val session = FakePrimRezSession(selfId = selfId)
        val target = Vec3(130f, 128f, 25f)
        val correlator = RezzedPrimCorrelator(session, rezObjectTimeoutMs = 10_000L)

        var matched: MatchedRezzedPrim? = MatchedRezzedPrim(localId = -1L, needsDeselect = false)
        val job = launch {
            matched = correlator.awaitNextRezzedPrim(
                knownLocalIds = emptySet(),
                rezTarget = target,
                preset = PrimPreset.BOX,
            )
        }
        testScheduler.runCurrent()
        assertFalse(job.isCompleted)

        session.state.value = ConnectionState.DISCONNECTED
        job.join()
        assertNull(matched)
    }

    @Test
    fun `foliage correlator matches tree and NEW_TREE by normalized species and ignores wrong kind or species`() = runTest {
        val session = FakePrimRezSession(selfId = selfId)
        val correlator = RezzedPrimCorrelator(session, rezObjectTimeoutMs = 5_000L)
        val target = correlator.rezFoliage(pcode = PCode.NEW_TREE, speciesId = 1)
        assertNotNull(target)
        assertEquals(
            listOf(Triple(PCode.NEW_TREE, 1, SimObject.FLAGS_CREATE_SELECTED)),
            session.sentFoliageCalls,
        )

        // Wrong kind (grass) and wrong species (tree species 0) should be ignored.
        session.emitSimObject(
            localId = 5001L,
            pcode = PCode.GRASS,
            treeSpecies = 1,
            updateFlags = SimObject.FLAGS_CREATE_SELECTED,
            position = target!!,
        )
        session.emitSimObject(
            localId = 5002L,
            pcode = PCode.TREE,
            treeSpecies = 0,
            updateFlags = SimObject.FLAGS_CREATE_SELECTED,
            position = target,
        )
        // Matching tree species 1 (Oak) echoed with wire PCode.TREE should correlate.
        session.emitSimObject(
            localId = 5003L,
            pcode = PCode.TREE,
            treeSpecies = 1,
            updateFlags = SimObject.FLAGS_CREATE_SELECTED,
            position = Vec3(target.x + 0.25f, target.y, target.z),
        )

        val matched = correlator.awaitNextRezzedFoliage(
            knownLocalIds = emptySet(),
            rezTarget = target,
            pcode = PCode.NEW_TREE,
            speciesId = 1,
        )
        assertEquals(MatchedRezzedPrim(localId = 5003L, needsDeselect = true), matched)
    }

    @Test
    fun `foliage correlator inspects unknown-owner grass when FLAGS_CREATE_SELECTED is absent`() = runTest {
        val session = FakePrimRezSession(selfId = selfId)
        val correlator = RezzedPrimCorrelator(session, rezObjectTimeoutMs = 5_000L)
        val target = correlator.rezFoliage(pcode = PCode.GRASS, speciesId = 3)!!

        val grassLocalId = 6001L
        val grassFullId = UUID(0x5555, grassLocalId)
        session.onInspectObject = { localId ->
            if (localId == grassLocalId) {
                session.emitOwnerProperty(grassFullId, selfId)
            }
        }
        session.emitSimObject(
            localId = grassLocalId,
            fullId = grassFullId,
            pcode = PCode.GRASS,
            treeSpecies = 3,
            updateFlags = 0L,
            position = target,
        )

        val matched = correlator.awaitNextRezzedFoliage(
            knownLocalIds = emptySet(),
            rezTarget = target,
            pcode = PCode.GRASS,
            speciesId = 3,
        )
        assertEquals(MatchedRezzedPrim(localId = grassLocalId, needsDeselect = true), matched)
        assertEquals(listOf(grassLocalId), session.inspectedLocalIds)
    }
}
