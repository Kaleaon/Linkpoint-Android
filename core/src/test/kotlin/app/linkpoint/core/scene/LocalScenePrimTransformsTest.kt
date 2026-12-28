package app.linkpoint.core.scene

import app.linkpoint.core.sim.LocalScenePrim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LocalScenePrimTransformsTest {

    @Test
    fun resolvesRootPrimAndRotatedLinkedChild() {
        val rootRot = Quat.fromEulerDegrees(0f, 0f, 90f)
        val childLocalRot = Quat.fromEulerDegrees(0f, 0f, -45f)
        val root = LocalScenePrim(
            localId = 1L,
            name = "Root",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 0L,
            rotation = rootRot,
        )
        val child = LocalScenePrim(
            localId = 2L,
            name = "Child",
            x = 2f,
            y = 0f,
            z = 1f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 1L,
            rotation = childLocalRot,
        )

        val resolved = resolveLocalScenePrimWorldTransforms(listOf(child, root))
        val rootWorld = resolved[1L]!!
        val childWorld = resolved[2L]!!

        assertVec3Equals(Vec3(128f, 128f, 25f), rootWorld.position, 1e-4f)
        assertQuatEquivalent(rootRot, rootWorld.rotation, 1e-4f)

        // +90 deg Z rotates local (2, 0, 1) to world (0, 2, 1).
        assertVec3Equals(Vec3(128f, 130f, 26f), childWorld.position, 1e-4f)
        assertQuatEquivalent(Quat.fromEulerDegrees(0f, 0f, 45f), childWorld.rotation, 1e-4f)
    }

    @Test
    fun resolvesMultiLevelParentChainAndCapsAtDepth8() {
        val prims = (1..10).map { idx ->
            LocalScenePrim(
                localId = idx.toLong(),
                name = "P$idx",
                x = 1f,
                y = 0f,
                z = 0f,
                sx = 1f,
                sy = 1f,
                sz = 1f,
                parentId = if (idx == 1) 0L else (idx - 1).toLong(),
            )
        }
        val byId = prims.associateBy { it.localId }

        // Depth 8 from prim 9 reaches prim 1 (9 prims summed -> x = 9).
        val prim9World = resolveLocalScenePrimWorldTransform(prims[8], byId)
        assertVec3Equals(Vec3(9f, 0f, 0f), prim9World.position, 1e-4f)

        // Prim 10 has 9 ancestors; traversal caps at 8 hops (prims 10..2 -> x = 9).
        val prim10World = resolveLocalScenePrimWorldTransform(prims[9], byId)
        assertVec3Equals(Vec3(9f, 0f, 0f), prim10World.position, 1e-4f)
    }

    @Test
    fun fallsBackSafelyOnMissingParentAndCycles() {
        val orphanRot = Quat.fromEulerDegrees(0f, 0f, 30f)
        val orphan = LocalScenePrim(
            localId = 10L,
            name = "Orphan",
            x = 5f,
            y = 6f,
            z = 7f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 999L,
            rotation = orphanRot,
        )
        val selfCycle = LocalScenePrim(
            localId = 20L,
            name = "SelfCycle",
            x = 3f,
            y = 4f,
            z = 5f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 20L,
            rotation = Quat.fromEulerDegrees(0f, 0f, 45f),
        )
        val cycleA = LocalScenePrim(
            localId = 30L,
            name = "CycleA",
            x = 1f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 31L,
        )
        val cycleB = LocalScenePrim(
            localId = 31L,
            name = "CycleB",
            x = 2f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 30L,
        )

        val resolved = resolveLocalScenePrimWorldTransforms(listOf(orphan, selfCycle, cycleA, cycleB))

        assertVec3Equals(Vec3(5f, 6f, 7f), resolved[10L]!!.position, 1e-4f)
        assertQuatEquivalent(orphanRot, resolved[10L]!!.rotation, 1e-4f)

        assertVec3Equals(Vec3(3f, 4f, 5f), resolved[20L]!!.position, 1e-4f)
        assertQuatEquivalent(Quat.fromEulerDegrees(0f, 0f, 45f), resolved[20L]!!.rotation, 1e-4f)

        // 2-node cycle stops when revisiting cycleA instead of looping infinitely.
        assertVec3Equals(Vec3(3f, 0f, 0f), resolved[30L]!!.position, 1e-4f)
        assertVec3Equals(Vec3(3f, 0f, 0f), resolved[31L]!!.position, 1e-4f)
    }

    private fun assertVec3Equals(expected: Vec3, actual: Vec3, eps: Float) {
        assertEquals("x mismatch: expected=$expected actual=$actual", expected.x, actual.x, eps)
        assertEquals("y mismatch: expected=$expected actual=$actual", expected.y, actual.y, eps)
        assertEquals("z mismatch: expected=$expected actual=$actual", expected.z, actual.z, eps)
    }

    private fun assertQuatEquivalent(expected: Quat, actual: Quat, eps: Float) {
        val dot = abs(expected.normalized().dot(actual.normalized()))
        assertTrue("Quat mismatch: expected=$expected actual=$actual (|dot|=$dot)", dot >= 1f - eps)
    }
}
