package app.linkpoint.core.scene

import app.linkpoint.core.sim.LocalScenePrim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LinksetRulesTest {

    @Test
    fun canonicalConstantsMatchSecondLifeLimits() {
        assertEquals(255, LinksetRules.MAX_LINKSET_PRIMS)
        assertEquals(54f, LinksetRules.MAX_LINK_DISTANCE_METERS, 0f)
        assertEquals(8, LinksetRules.MAX_PARENT_DEPTH)
        assertEquals(LinksetRules.MAX_LINKSET_PRIMS, StudioPlanRezCoordinator.MAX_LINKSET_PRIMS)
        assertEquals(LinksetRules.MAX_LINKSET_PRIMS, OxpImportCoordinator.MAX_LINKSET_PRIMS)
        assertEquals(LinksetRules.MAX_LINK_DISTANCE_METERS, OXP_MAX_LINK_DISTANCE_METERS, 0f)
    }

    @Test
    fun resolveRootIdHandlesNestedChainsMissingParentsCyclesAndDepthCap() {
        val parents = mapOf(
            1L to 0L,
            2L to 1L,
            3L to 2L,
            4L to 3L,
            10L to 999L, // Missing parent -> stops at 10L
            20L to 21L, // Cycle 20 <-> 21
            21L to 20L,
        )
        assertEquals(1L, LinksetRules.resolveRootId(4L, parentIdOf = { parents[it] }))
        assertEquals(10L, LinksetRules.resolveRootId(10L, parentIdOf = { parents[it] }))

        val cycleRoot = LinksetRules.resolveRootId(20L, parentIdOf = { parents[it] })
        assertTrue(cycleRoot == 20L || cycleRoot == 21L)

        // Depth cap of 8 matches SceneStore.worldTransform.
        val deepChain = (1L..12L).associateWith { id -> if (id == 1L) 0L else id - 1L }
        assertEquals(4L, LinksetRules.resolveRootId(12L, parentIdOf = { deepChain[it] }))
    }

    @Test
    fun collectTransitiveDescendantsWalksNestedTreesAndGuardsCycles() {
        val objects = listOf(
            simObject(1L, parentId = 0L),
            simObject(2L, parentId = 1L),
            simObject(3L, parentId = 2L),
            simObject(4L, parentId = 3L),
            simObject(5L, parentId = 0L),
            simObject(6L, parentId = 5L),
            // Cycle: 10 -> 11 -> 10
            simObject(10L, parentId = 11L),
            simObject(11L, parentId = 10L),
        )

        val fromRoot = LinksetRules.collectTransitiveDescendants(
            seedIds = listOf(1L),
            objects = objects,
            includeSeeds = true,
        )
        assertEquals(setOf(1L, 2L, 3L, 4L), fromRoot)

        val strictDescendants = LinksetRules.collectTransitiveDescendants(
            seedIds = listOf(2L),
            objects = objects,
            includeSeeds = false,
        )
        assertEquals(setOf(3L, 4L), strictDescendants)

        val cycleResult = LinksetRules.collectTransitiveDescendants(
            seedIds = listOf(10L),
            objects = objects,
            includeSeeds = true,
        )
        assertEquals(setOf(10L, 11L), cycleResult)
    }

    @Test
    fun collectLinksetMembersExpandsFromChildOrRootSeeds() {
        val objects = listOf(
            simObject(1L, parentId = 0L),
            simObject(2L, parentId = 1L),
            simObject(3L, parentId = 2L),
            simObject(10L, parentId = 0L),
            simObject(11L, parentId = 10L),
            simObject(99L, parentId = 0L),
        )

        // Selecting a nested grandchild from linkset 1 and the root of linkset 10 expands both full linksets.
        val members = LinksetRules.collectLinksetMembers(
            seedIds = listOf(3L, 10L),
            objects = objects,
        )
        assertEquals(setOf(1L, 2L, 3L, 10L, 11L), members)
    }

    @Test
    fun maxLinkDistanceMetersMeasuresPairwiseSpanAndRejectsNonFinite() {
        assertEquals(0f, LinksetRules.maxLinkDistanceMeters(emptyList()), 0f)
        assertEquals(0f, LinksetRules.maxLinkDistanceMeters(listOf(Vec3(128f, 128f, 25f))), 0f)
        assertEquals(
            60f,
            LinksetRules.maxLinkDistanceMeters(
                listOf(
                    Vec3(128f, 128f, 25f),
                    Vec3(98f, 128f, 25f),
                    Vec3(158f, 128f, 25f),
                ),
            ),
            1e-4f,
        )
        assertTrue(
            LinksetRules.maxLinkDistanceMeters(
                listOf(Vec3(0f, 0f, 0f), Vec3(Float.NaN, 0f, 0f)),
            ).isInfinite(),
        )
    }

    @Test
    fun measureProjectLinksetSpanHandlesBothParentLocalAndRegionSpaceProjects() {
        // Parent-local project exported from OfflineBuildStudioState: root at (128,128,25), child at (+2,0,0).
        val localPrims = listOf(
            LocalScenePrim(localId = 1L, name = "Root", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f, parentId = 0L),
            LocalScenePrim(localId = 2L, name = "Child", x = 2f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f, parentId = 1L),
        )
        val localSpan = LinksetRules.measureProjectLinksetSpanMeters(
            members = localPrims,
            primsByLocalId = localPrims.associateBy { it.localId },
        )
        assertEquals(2f, localSpan, 1e-4f)

        // Region-space project: root at (128,128,25), child at (185,128,25) -> 57 m span.
        val wideRegionPrims = listOf(
            LocalScenePrim(localId = 1L, name = "Root", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f, parentId = 0L),
            LocalScenePrim(localId = 2L, name = "Wide Child", x = 185f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f, parentId = 1L),
        )
        val wideSpan = LinksetRules.measureProjectLinksetSpanMeters(
            members = wideRegionPrims,
            primsByLocalId = wideRegionPrims.associateBy { it.localId },
        )
        assertEquals(57f, wideSpan, 1e-4f)
    }

    private fun simObject(localId: Long, parentId: Long): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        parentId = parentId,
    )
}
