package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.HudPick
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.HudTapOutcome
import app.linkpoint.viewer.world.shared.SharedHudControlCoordinator
import app.linkpoint.viewer.world.shared.SharedWornHudTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class HudTapMacroResolverTest {

    private val hudPoint = AttachmentPoint.ALL.first { it.id == AttachmentPoint.HUD_TOP_LEFT }

    private fun buildHudScene(
        ownLocalId: Long,
        rootLocalId: Long,
        rootFullId: UUID,
        attachItemId: UUID?,
        childLocalId: Long,
        childFullId: UUID,
        childPos: Vec3 = Vec3(0.05f, 0.12f, -0.04f),
    ): SceneStore {
        val scene = SceneStore()
        val avatarFullId = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = ownLocalId,
                fullId = avatarFullId,
                parentId = 0L,
                pcode = PCode.AVATAR,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = rootLocalId,
                fullId = rootFullId,
                parentId = ownLocalId,
                attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
                attachItemId = attachItemId,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = childLocalId,
                fullId = childFullId,
                parentId = rootLocalId,
                position = childPos,
                rotation = Quat.IDENTITY,
            ),
        )
        return scene
    }

    @Test
    fun resolvesMacroAcrossRegionCrossingWhenLocalIdsChangeByAttachItemAndChildFullId() {
        val attachItemId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val childFullId = UUID.randomUUID()

        val initialScene = buildHudScene(
            ownLocalId = 10L,
            rootLocalId = 100L,
            rootFullId = rootFullId,
            attachItemId = attachItemId,
            childLocalId = 101L,
            childFullId = childFullId,
        )
        val hit = HudPickHit(
            hudRootId = 100L,
            point = hudPoint,
            pick = HudPick(
                localId = 101L,
                faceIndex = 2,
                position = Vec3(0.05f, 0.12f, -0.04f),
                uv = Vec3(0.4f, 0.6f, 0f),
                st = Vec3(0.4f, 0.6f, 0f),
                depth = 1f,
            ),
            position = Vec3(0.05f, 0.12f, -0.04f),
        )
        val names = mapOf(rootFullId to "AO HUD", childFullId to "SitButton")
        val macro = HudTapMacroResolver.captureFromHit(
            hit = hit,
            scene = initialScene,
            knownName = { names[it] },
            label = "AO Sit",
            id = "macro-sit",
        )
        assertNotNull(macro)
        assertEquals(HudStableKey.AttachItem(attachItemId), macro!!.hudKey)

        // Simulate region crossing: all localIds change, fullIds remain intact.
        val nextRegionScene = buildHudScene(
            ownLocalId = 20L,
            rootLocalId = 500L,
            rootFullId = rootFullId,
            attachItemId = attachItemId,
            childLocalId = 505L,
            childFullId = childFullId,
        )
        val resolved = HudTapMacroResolver.resolve(
            macro = macro,
            scene = nextRegionScene,
            ownLocalId = 20L,
            knownName = { names[it] },
            canShowHud = { true },
            canTouchHud = { _, _ -> true },
        )
        assertTrue("Expected Resolved, got $resolved", resolved is HudTapMacroResolution.Resolved)
        val ok = resolved as HudTapMacroResolution.Resolved
        assertEquals(500L, ok.rootLocalId)
        assertEquals(505L, ok.targetLocalId)
        assertEquals(2, ok.faceIndex)
    }

    @Test
    fun fallsBackToChildNameThenNearestRelativeTransformForUnnamedChildPrims() {
        val attachItemId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val origChildFullId = UUID.randomUUID()
        val newChildFullId = UUID.randomUUID()
        val otherChildFullId = UUID.randomUUID()

        val initialScene = buildHudScene(
            ownLocalId = 10L,
            rootLocalId = 100L,
            rootFullId = rootFullId,
            attachItemId = attachItemId,
            childLocalId = 101L,
            childFullId = origChildFullId,
            childPos = Vec3(0.10f, 0.20f, 0.0f),
        )
        val hit = HudPickHit(
            hudRootId = 100L,
            point = hudPoint,
            pick = HudPick(
                localId = 101L,
                faceIndex = 4,
                position = Vec3(0.10f, 0.20f, 0.0f),
                uv = Vec3(0.5f, 0.5f, 0f),
                st = Vec3(0.5f, 0.5f, 0f),
                depth = 1f,
            ),
            position = Vec3(0.10f, 0.20f, 0.0f),
        )
        val macro = HudTapMacroResolver.captureFromHit(
            hit = hit,
            scene = initialScene,
            knownName = { null },
            label = "Alpha Feet",
        )!!

        // Re-rezzed HUD with brand-new child fullIds and no names: must resolve by nearest relative position.
        val reRezzedScene = buildHudScene(
            ownLocalId = 30L,
            rootLocalId = 600L,
            rootFullId = UUID.randomUUID(),
            attachItemId = attachItemId,
            childLocalId = 601L,
            childFullId = newChildFullId,
            childPos = Vec3(0.11f, 0.19f, 0.0f),
        )
        reRezzedScene.putForTest(
            SimObject(
                localId = 602L,
                fullId = otherChildFullId,
                parentId = 600L,
                position = Vec3(0.90f, 0.90f, 0.0f),
                rotation = Quat.IDENTITY,
            ),
        )
        val resolved = HudTapMacroResolver.resolve(
            macro = macro,
            scene = reRezzedScene,
            ownLocalId = 30L,
            knownName = { null },
            canShowHud = { true },
            canTouchHud = { _, _ -> true },
        )
        assertTrue("Expected Resolved by relative transform, got $resolved", resolved is HudTapMacroResolution.Resolved)
        assertEquals(601L, (resolved as HudTapMacroResolution.Resolved).targetLocalId)
    }

    @Test
    fun enforcesRlvaShowHudAndTouchHudGuardsAndDetachedHudFailure() {
        val attachItemId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val childFullId = UUID.randomUUID()
        val scene = buildHudScene(
            ownLocalId = 10L,
            rootLocalId = 100L,
            rootFullId = rootFullId,
            attachItemId = attachItemId,
            childLocalId = 101L,
            childFullId = childFullId,
        )
        val macro = HudTapMacro(
            id = "m1",
            label = "Smile",
            hudKey = HudStableKey.AttachItem(attachItemId),
            hudLabel = "Face HUD",
            childFullId = childFullId,
            childName = "SmileBtn",
        )

        val blockedShow = HudTapMacroResolver.resolve(
            macro = macro,
            scene = scene,
            ownLocalId = 10L,
            knownName = { null },
            canShowHud = { false },
            canTouchHud = { _, _ -> true },
        )
        assertTrue(blockedShow is HudTapMacroResolution.BlockedByRlva)
        assertTrue((blockedShow as HudTapMacroResolution.BlockedByRlva).hudHidden)

        val blockedTouch = HudTapMacroResolver.resolve(
            macro = macro,
            scene = scene,
            ownLocalId = 10L,
            knownName = { null },
            canShowHud = { true },
            canTouchHud = { _, _ -> false },
        )
        assertTrue(blockedTouch is HudTapMacroResolution.BlockedByRlva)
        assertFalse((blockedTouch as HudTapMacroResolution.BlockedByRlva).hudHidden)

        val detached = HudTapMacroResolver.resolve(
            macro = macro,
            scene = SceneStore(),
            ownLocalId = 10L,
            knownName = { null },
            canShowHud = { true },
            canTouchHud = { _, _ -> true },
        )
        assertTrue(detached is HudTapMacroResolution.HudNotWorn)
    }

    @Test
    fun multiHudStateAndPersistenceControllerRoundTripMacrosAndClearOnAccountReset() {
        val state = MultiHudState()
        val persistedByAccount = mutableMapOf<Pair<UUID, String>, List<HudTapMacro>>()
        var lastSave: List<HudTapMacro>? = null
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val controller = MultiHudPersistenceController(
                multiHudState = state,
                loadPersisted = { _, _ -> emptyList() },
                savePersisted = { _, _, _ -> },
                scope = testScope,
                debounceMs = 0L,
                loadMacros = { avatarId, gridScope -> persistedByAccount[avatarId to gridScope].orEmpty() },
                saveMacros = { avatarId, macros, gridScope ->
                    persistedByAccount[avatarId to gridScope] = macros
                    lastSave = macros
                },
            )

            val avatarA = UUID.randomUUID()
            val hudKey = HudStableKey.ObjectUuid(UUID.randomUUID())
            val m1 = HudTapMacro(id = "m1", label = "AO Sit", hudKey = hudKey, hudLabel = "AO HUD")
            val m2 = HudTapMacro(id = "m2", label = "Alpha Feet", hudKey = hudKey, hudLabel = "Body HUD")

            controller.bindAndHydrate(avatarA, "secondlife")
            assertTrue(state.addHudTapMacro(m1))
            assertTrue(state.addHudTapMacro(m2))
            controller.onMutation(immediate = false)
            controller.flushPending()
            assertEquals(listOf("m1", "m2"), lastSave?.map { it.id })

            // Reorder and rename.
            assertTrue(state.reorderHudTapMacro("m2", -1))
            assertTrue(state.renameHudTapMacro("m2", "Feet Hide"))
            controller.onMutation(immediate = true)
            controller.flushPending()
            assertEquals(listOf("m2", "m1"), persistedByAccount[avatarA to "secondlife"]?.map { it.id })
            assertEquals("Feet Hide", persistedByAccount[avatarA to "secondlife"]?.first()?.label)

            // Account switch resets in-memory macros and isolates per (avatarId, gridScope).
            val avatarB = UUID.randomUUID()
            controller.bindAndHydrate(avatarB, "secondlife")
            assertTrue(state.hudTapMacros.isEmpty())

            // Switching back rehydrates avatarA's saved macros.
            controller.bindAndHydrate(avatarA, "secondlife")
            assertEquals(listOf("m2", "m1"), state.hudTapMacros.map { it.id })

            // Delete macro.
            assertTrue(state.deleteHudTapMacro("m1"))
            assertEquals(listOf("m2"), state.hudTapMacros.map { it.id })

            // Verify executeHudTapMacro replays beginTouch + endTouch cleanly and obeys RLVa.
            val beginCalls = mutableListOf<Long>()
            val endCalls = mutableListOf<Long>()
            val attachItemId = UUID.randomUUID()
            val rootId = UUID.randomUUID()
            val childId = UUID.randomUUID()
            val scene = buildHudScene(
                ownLocalId = 10L,
                rootLocalId = 100L,
                rootFullId = rootId,
                attachItemId = attachItemId,
                childLocalId = 101L,
                childFullId = childId,
            )
            val coord = SharedHudControlCoordinator(
                multiHudState = state,
                wornHudTracker = SharedWornHudTracker(
                    scene = scene,
                    knownName = { null },
                ),
                isDestroyed = { false },
                isStereoPreviewEnabled = { false },
                isDiagnosticPickMode = { false },
                surfaceProvider = { null },
                invalidateVirtualNodes = {},
                performHaptic = { _, _ -> },
                focusedHudNodeProvider = { null },
                surfaceSizeProvider = { 1080 to 1920 },
                pickAt = { _, _, _, _ -> null },
                pickHud = { _, _, _, _, _, _ -> null },
                onTap = { _, _, _, _ -> HudTapOutcome.MISS },
                activateVirtualPrim = { _, _, _, _, _ -> false },
                beginTouchObject = { localId, _, _, _, _, _, _ ->
                    beginCalls += localId
                    true
                },
                updateTouchObject = { _, _, _, _, _, _, _ -> },
                endTouchObject = { localId, _, _, _, _, _, _ -> endCalls += localId },
                canShowHudProvider = { true },
                canTouchHudProvider = { _, _ -> true },
            )
            val execRes = coord.executeHudTapMacro(
                macro = HudTapMacro(
                    id = "exec1",
                    label = "Test",
                    hudKey = HudStableKey.AttachItem(attachItemId),
                    hudLabel = "HUD",
                    childFullId = childId,
                ),
                scene = scene,
                ownLocalId = 10L,
                knownName = { null },
            )
            assertTrue(execRes is HudTapMacroResolution.Resolved)
            assertEquals(listOf(101L), beginCalls)
            assertEquals(listOf(101L), endCalls)
        } finally {
            testScope.cancel()
        }
    }

    @Test
    fun resolvesMacroForWhitelistedChildPrimWhileBlockingLockedSiblingUnderRlvaTouchHud() {
        val attachItemId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val allowedChildFullId = UUID.randomUUID()
        val blockedChildFullId = UUID.randomUUID()
        val scene = buildHudScene(
            ownLocalId = 10L,
            rootLocalId = 100L,
            rootFullId = rootFullId,
            attachItemId = attachItemId,
            childLocalId = 101L,
            childFullId = allowedChildFullId,
        )
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = blockedChildFullId,
                parentId = 100L,
                position = Vec3(0.05f, -0.12f, -0.04f),
                rotation = Quat.IDENTITY,
            ),
        )

        val rlva = app.linkpoint.core.tools.RlvaEngine(enabled = true)
        val controller = UUID.randomUUID()
        val _ = rlva.processCommand(controller, "Cuffs", "@touchhud=n,touchhud:$allowedChildFullId=add")

        val allowedMacro = HudTapMacro(
            id = "m-allowed",
            label = "Allowed Button",
            hudKey = HudStableKey.AttachItem(attachItemId),
            hudLabel = "Control HUD",
            childFullId = allowedChildFullId,
        )
        val blockedMacro = HudTapMacro(
            id = "m-blocked",
            label = "Blocked Button",
            hudKey = HudStableKey.AttachItem(attachItemId),
            hudLabel = "Control HUD",
            childFullId = blockedChildFullId,
        )

        val allowedRes = HudTapMacroResolver.resolve(
            macro = allowedMacro,
            scene = scene,
            ownLocalId = 10L,
            knownName = { null },
            canShowHud = rlva::canShowHud,
            canTouchHud = rlva::canTouchHud,
        )
        assertTrue("Expected Resolved for whitelisted child, got $allowedRes", allowedRes is HudTapMacroResolution.Resolved)
        assertEquals(101L, (allowedRes as HudTapMacroResolution.Resolved).targetLocalId)

        val blockedRes = HudTapMacroResolver.resolve(
            macro = blockedMacro,
            scene = scene,
            ownLocalId = 10L,
            knownName = { null },
            canShowHud = rlva::canShowHud,
            canTouchHud = rlva::canTouchHud,
        )
        assertEquals(HudTapMacroResolution.BlockedByRlva(hudHidden = false), blockedRes)

        // Per-prim @touchthis on either the child or root still blocks the whitelisted child macro.
        val _ = rlva.processCommand(controller, "Cuffs", "@touchthis:$rootFullId=n")
        val deniedByRoot = HudTapMacroResolver.resolve(
            macro = allowedMacro,
            scene = scene,
            ownLocalId = 10L,
            knownName = { null },
            canShowHud = rlva::canShowHud,
            canTouchHud = rlva::canTouchHud,
        )
        assertEquals(HudTapMacroResolution.BlockedByRlva(hudHidden = false), deniedByRoot)
    }
}
