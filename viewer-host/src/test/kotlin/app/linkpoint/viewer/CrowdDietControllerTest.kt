package app.linkpoint.viewer

import app.linkpoint.core.CrowdDietDetachBatchResult
import app.linkpoint.core.CrowdDietDetachTarget
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TryOnAttachmentRecord
import app.linkpoint.core.TryOnBlockedSlot
import app.linkpoint.core.TryOnOutfitSandbox
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.TryOnRevertFailureReason
import app.linkpoint.core.TryOnRevertResult
import app.linkpoint.core.TryOnUnresolvedItem
import app.linkpoint.core.model.AttachmentResourcesReport
import app.linkpoint.core.model.AttachmentScriptEntry
import app.linkpoint.core.model.ScriptResourceSummary
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.scene.AttachmentComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.UiText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class CrowdDietControllerTest {

    private companion object {
        const val POINT_SKULL = 2
        const val POINT_SPINE = 9
        const val POINT_NECK = 39
        const val POINT_HUD_CENTER = 35
    }

    private class FakeCrowdDietGateway : CrowdDietGateway {
        var connected = true
        var tryOnActive = false
        val rlvaBlockedItemIds = mutableSetOf<UUID>()
        var currentComplexity: AvatarComplexityReport? = null
        var capturedSnapshots = 0
        var shedCalls = 0
        val excludedSnapshotItemIds = mutableSetOf<UUID>()
        var lastShedTargets: List<CrowdDietDetachTarget> = emptyList()
        var lastRestoreSnapshot: TryOnOutfitSnapshot? = null
        var lastRestoreAttachmentIds: Set<UUID>? = null
        var nextShedResult: ((List<CrowdDietDetachTarget>) -> CrowdDietDetachBatchResult)? = null
        var nextRestoreResult: TryOnRevertResult = TryOnRevertResult(restoredAttachmentCount = 1)

        override fun isConnected(): Boolean = connected

        override fun isTryOnSessionActive(): Boolean = tryOnActive

        override fun captureSnapshot(complexityReport: AvatarComplexityReport?): TryOnOutfitSnapshot {
            capturedSnapshots++
            return TryOnOutfitSnapshot(
                capturedAtMs = 1_000L * capturedSnapshots,
                baseOutfitFolderId = null,
                cofTargetIds = emptySet(),
                wearableOrderDescriptions = emptyMap(),
                wearablesBySlot = emptyMap(),
                attachmentsByItemId = complexityReport?.attachments.orEmpty().mapNotNull { attachment ->
                    val itemId = attachment.attachItemId?.takeUnless { it in excludedSnapshotItemIds } ?: return@mapNotNull null
                    itemId to TryOnAttachmentRecord(
                        itemId = itemId,
                        name = attachment.displayName.orEmpty(),
                        pointId = attachment.attachmentPoint,
                        pointLabel = TryOnOutfitSandbox.formatAttachmentPointLabel(attachment.attachmentPoint),
                    )
                }.toMap(),
                totalArcScore = complexityReport?.score,
            )
        }

        override fun resolveComplexity(): AvatarComplexityReport? = currentComplexity

        override fun isDetachBlockedByRlva(itemId: UUID?, localId: Long?, pointId: Int): String? = if (itemId != null && itemId in rlvaBlockedItemIds) "RLVa @detach=n" else null

        override suspend fun shedAttachments(targets: List<CrowdDietDetachTarget>): CrowdDietDetachBatchResult {
            shedCalls++
            lastShedTargets = targets
            return nextShedResult?.invoke(targets) ?: CrowdDietDetachBatchResult(
                detachedItemIds = targets.mapNotNull { it.itemId }.toSet(),
                detachedLocalIds = targets.mapNotNull { it.localId }.toSet(),
            )
        }

        override suspend fun restoreShedAttachments(
            snapshot: TryOnOutfitSnapshot,
            shedItemIds: Set<UUID>,
        ): TryOnRevertResult {
            lastRestoreSnapshot = snapshot
            lastRestoreAttachmentIds = shedItemIds
            return nextRestoreResult
        }
    }

    private fun sampleComplexityReport(
        wingsId: UUID = UUID.fromString("11111111-0000-4000-8000-000000000001"),
        hairId: UUID = UUID.fromString("11111111-0000-4000-8000-000000000002"),
        collarId: UUID = UUID.fromString("11111111-0000-4000-8000-000000000003"),
        hudId: UUID = UUID.fromString("11111111-0000-4000-8000-000000000004"),
    ): AvatarComplexityReport = AvatarComplexityReport(
        avatarId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        localId = 100L,
        score = 135_000,
        attachmentCount = 4,
        triangleEstimate = 80_000,
        isJellyDoll = false,
        attachments = listOf(
            AttachmentComplexity(
                localId = 1L,
                fullId = wingsId,
                attachItemId = wingsId,
                attachmentPoint = POINT_SPINE,
                displayName = "Feathered Wings",
                score = 45_000,
                triangleEstimate = 40_000,
                isMesh = true,
            ),
            AttachmentComplexity(
                localId = 2L,
                fullId = hairId,
                attachItemId = hairId,
                attachmentPoint = POINT_SKULL,
                displayName = "Flexi Hair",
                score = 35_000,
                triangleEstimate = 25_000,
                isMesh = true,
            ),
            AttachmentComplexity(
                localId = 3L,
                fullId = collarId,
                attachItemId = collarId,
                attachmentPoint = POINT_NECK,
                displayName = "RLVa Collar",
                score = 25_000,
                triangleEstimate = 10_000,
                isMesh = true,
            ),
            AttachmentComplexity(
                localId = 4L,
                fullId = hudId,
                attachItemId = hudId,
                attachmentPoint = POINT_HUD_CENTER,
                displayName = "Mesh Body HUD",
                score = 20_000,
                triangleEstimate = 5_000,
                isMesh = false,
            ),
        ),
    )

    private fun sampleScriptReport(
        wingsId: UUID = UUID.fromString("11111111-0000-4000-8000-000000000001"),
        hairId: UUID = UUID.fromString("11111111-0000-4000-8000-000000000002"),
        hudId: UUID = UUID.fromString("11111111-0000-4000-8000-000000000004"),
    ): AttachmentResourcesReport = AttachmentResourcesReport(
        summary = ScriptResourceSummary(
            usedMemoryBytes = 4_200_000L,
            availableMemoryBytes = 10_000_000L,
            usedUrls = 4,
            availableUrls = 20,
        ),
        attachments = listOf(
            AttachmentScriptEntry(
                objectId = hairId,
                name = "Flexi Hair",
                attachmentPoint = "Skull",
                memoryBytes = 2_400_000L,
                urls = 2,
            ),
            AttachmentScriptEntry(
                objectId = wingsId,
                name = "Feathered Wings",
                attachmentPoint = "Spine",
                memoryBytes = 600_000L,
                urls = 1,
            ),
            AttachmentScriptEntry(
                objectId = hudId,
                name = "Mesh Body HUD",
                attachmentPoint = "HUD Center",
                memoryBytes = 1_200_000L,
                urls = 1,
            ),
        ),
    )

    @Test
    fun plannerExcludesHudsAndRlvaLocksAndRanksByPreset() {
        val wingsId = UUID.fromString("11111111-0000-4000-8000-000000000001")
        val hairId = UUID.fromString("11111111-0000-4000-8000-000000000002")
        val collarId = UUID.fromString("11111111-0000-4000-8000-000000000003")
        val hudId = UUID.fromString("11111111-0000-4000-8000-000000000004")

        val complexity = sampleComplexityReport(wingsId, hairId, collarId, hudId)
        val scripts = sampleScriptReport(wingsId, hairId, hudId)

        val arcPlan = CrowdDietPlanner.buildPlan(
            preset = CrowdDietPreset.UNDER_80K_ARC,
            complexityReport = complexity,
            scriptReport = scripts,
            isDetachBlockedByRlva = { itemId, _, _ -> if (itemId == collarId) "Locked" else null },
        )
        assertTrue(arcPlan.exceedsCrowdThreshold)
        assertEquals(listOf(wingsId, hairId), arcPlan.candidatesToShed.map { it.itemId })
        assertEquals(listOf(collarId), arcPlan.lockedCandidates.map { it.itemId })
        assertFalse("HUD must never be selected for auto-shed", arcPlan.candidatesToShed.any { it.itemId == hudId })
        assertEquals(55_000, arcPlan.projectedArc)

        val scriptsPlan = CrowdDietPlanner.buildPlan(
            preset = CrowdDietPreset.TRIM_HEAVY_SCRIPTS,
            complexityReport = complexity,
            scriptReport = scripts,
            isDetachBlockedByRlva = { itemId, _, _ -> if (itemId == collarId) "Locked" else null },
        )
        assertTrue(scriptsPlan.exceedsCrowdThreshold)
        assertEquals(hairId, scriptsPlan.candidatesToShed.first().itemId)
        assertFalse("HUD must never be selected for script trim", scriptsPlan.candidatesToShed.any { it.itemId == hudId })
    }

    @Test
    fun controllerStartRestorePartialRlvaAndClearLifecycle() = runTest {
        val wingsId = UUID.fromString("11111111-0000-4000-8000-000000000001")
        val hairId = UUID.fromString("11111111-0000-4000-8000-000000000002")
        val collarId = UUID.fromString("11111111-0000-4000-8000-000000000003")

        val gateway = FakeCrowdDietGateway().apply {
            rlvaBlockedItemIds += collarId
        }
        val controller = CrowdDietController(gateway)
        val complexity = sampleComplexityReport(wingsId, hairId, collarId)
        val scripts = sampleScriptReport(wingsId, hairId)

        // Blocked while Try-On demo session is active.
        gateway.tryOnActive = true
        val blockedResult = controller.startCrowdDiet(CrowdDietPreset.UNDER_80K_ARC, complexity, scripts)
        assertFalse(blockedResult.started)
        assertTrue(blockedResult.blockedByTryOn)
        assertFalse(controller.state.value.active)
        assertEquals(0, gateway.capturedSnapshots)

        // Normal start succeeds and captures in-memory baseline snapshot.
        gateway.tryOnActive = false
        val started = controller.startCrowdDiet(CrowdDietPreset.UNDER_80K_ARC, complexity, scripts)
        assertTrue(started.started)
        assertEquals(2, started.shedCount)
        assertEquals(80_000, started.estimatedArcSaved)
        assertTrue(controller.state.value.active)
        assertEquals(setOf(wingsId, hairId), controller.state.value.shedItemIds)
        assertNotNull(controller.state.value.baseline)

        // Partial RLVa block on restore keeps Crowd Diet active so user can retry.
        gateway.nextRestoreResult = TryOnRevertResult(
            restoredAttachmentCount = 1,
            blockedSlots = listOf(TryOnBlockedSlot(slotLabel = "Spine", reason = "RLVa @attach=n")),
        )
        val partialRestore = controller.restoreOutfit()
        assertFalse(partialRestore.isFullRevert)
        assertEquals(setOf(wingsId, hairId), gateway.lastRestoreAttachmentIds)
        assertTrue(
            "Partial RLVa block must keep Crowd Diet active so user can retry",
            controller.state.value.active,
        )
        assertTrue(controller.state.value.lastNoticeIsError)

        // Full restore clears active state and baseline.
        gateway.nextRestoreResult = TryOnRevertResult(restoredAttachmentCount = 2)
        val fullRestore = controller.restoreOutfit()
        assertTrue(fullRestore.isFullRevert)
        assertFalse(controller.state.value.active)
        assertNull(controller.state.value.baseline)
        assertTrue(controller.state.value.shedItems.isEmpty())

        // Re-start and verify disconnect clear() resets in-memory state cleanly.
        val _ = controller.startCrowdDiet(CrowdDietPreset.UNDER_80K_ARC, complexity, scripts)
        assertTrue(controller.state.value.active)
        controller.clear()
        assertFalse(controller.state.value.active)
        assertNull(controller.state.value.baseline)
        assertTrue(controller.state.value.shedItems.isEmpty())
    }

    @Test
    fun localOnlyAndMissingSnapshotAttachmentsAreNeverAutoShed() = runTest {
        val original = sampleComplexityReport()
        val localOnly = original.copy(
            attachments = original.attachments.map { it.copy(attachItemId = null) },
        )
        val gateway = FakeCrowdDietGateway()
        val controller = CrowdDietController(gateway)

        val plan = controller.buildPlan(CrowdDietPreset.UNDER_80K_ARC, localOnly)
        assertTrue(plan.exceedsCrowdThreshold)
        assertTrue(plan.candidatesToShed.isEmpty())
        assertFalse(controller.startCrowdDiet(complexityReport = localOnly).started)
        assertTrue(gateway.lastShedTargets.isEmpty())
        assertTrue(controller.state.value.lastNoticeIsError)

        // A report may contain a stable-looking item ID that is missing from the fresh
        // self snapshot. It must not be detached based solely on display complexity data.
        gateway.excludedSnapshotItemIds += original.attachments.mapNotNull { it.attachItemId }
        assertFalse(controller.startCrowdDiet(complexityReport = original).started)
        assertTrue(gateway.lastShedTargets.isEmpty())
        assertFalse(controller.state.value.active)
        assertTrue(controller.state.value.lastNoticeIsError)
    }

    @Test
    fun repeatedStartCapturesNewlyWornAttachmentAndPartialRestoreRetainsRecord() = runTest {
        val firstItem = sampleComplexityReport().attachments.first()
        val firstId = requireNotNull(firstItem.attachItemId)
        val secondItem = sampleComplexityReport().attachments[1]
        val secondId = requireNotNull(secondItem.attachItemId)
        val firstReport = sampleComplexityReport().copy(
            score = 125_000,
            attachments = listOf(firstItem),
        )
        val secondReport = firstReport.copy(
            score = 115_000,
            attachments = listOf(secondItem),
        )
        val gateway = FakeCrowdDietGateway()
        val controller = CrowdDietController(gateway)
        assertTrue(controller.startCrowdDiet(complexityReport = firstReport).started)
        assertTrue(controller.startCrowdDiet(complexityReport = secondReport).started)
        assertEquals(2, gateway.capturedSnapshots)
        assertEquals(setOf(firstId, secondId), controller.state.value.shedItemIds)
        assertEquals(setOf(firstId, secondId), controller.state.value.baseline?.attachmentsByItemId?.keys)

        // The renderer may still report the previously shed item until the next simulator update.
        // Repeated Start must not send a second detach or lose the original restore point.
        assertFalse(controller.startCrowdDiet(complexityReport = firstReport).started)
        assertEquals(3, gateway.capturedSnapshots)
        assertEquals(2, gateway.shedCalls)

        gateway.nextRestoreResult = TryOnRevertResult(
            restoredAttachmentCount = 1,
            unresolvedItems = listOf(TryOnUnresolvedItem(secondId, secondItem.displayName.orEmpty())),
        )
        val partial = controller.restoreOutfit()
        assertFalse(partial.isFullRevert)
        assertEquals(setOf(firstId, secondId), gateway.lastRestoreAttachmentIds)
        assertEquals(setOf(secondId), controller.state.value.shedItemIds)
        assertNotNull(controller.state.value.baseline?.attachmentsByItemId?.get(secondId))
        assertTrue(controller.state.value.active)

        gateway.nextRestoreResult = TryOnRevertResult(restoredAttachmentCount = 1)
        assertTrue(controller.restoreOutfit().isFullRevert)
        assertEquals(setOf(secondId), gateway.lastRestoreAttachmentIds)
        assertFalse(controller.state.value.active)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun safeArrivalRunsCrowdDietBeforeExecutingTeleportWhenOptedIn() = runTest {
        val events = mutableListOf<String>()
        val coordinator = PreTeleportReadinessCoordinator(
            scope = this,
            currentRegionProvider = { null },
            deviceTierProvider = { DeviceTier.STANDARD },
            mapBlocksProvider = { emptyMap() },
            mapBlocksFetchedAtMsProvider = { 0L },
            probeByGridCoords = { _, _, _ -> null },
            probeByRegionName = { name, _ ->
                MapBlockInfo(
                    x = 1000,
                    y = 1000,
                    name = name,
                    access = 13,
                    regionFlags = 0,
                    waterHeight = 20,
                    agents = 52,
                    mapImageId = UUID.randomUUID(),
                )
            },
            onArmSafeArrival = { events += "arm_safe_arrival" },
            onDeferHopStop = {},
            onBeforeSafeArrivalTeleport = { enableCrowdDiet ->
                if (enableCrowdDiet) {
                    events += "crowd_diet_shed"
                }
            },
        )

        coordinator.requestTeleport(
            PreTeleportRequest(
                displayTitle = "Music Fest Arena",
                regionName = "Music Fest Arena",
                x = 128,
                y = 128,
                z = 25,
                origin = PreTeleportOrigin.TELEPORT_SCREEN,
                executeTeleport = { events += "teleport" },
            ),
        )
        advanceUntilIdle()
        assertNotNull("Crowded region should surface readiness prompt", coordinator.pendingPrompt.value)

        coordinator.confirmSafeArrival(enableCrowdDiet = true)
        advanceUntilIdle()

        val shedIndex = events.indexOf("crowd_diet_shed")
        val teleportIndex = events.indexOf("teleport")
        assertTrue("Crowd Diet shed must run when opted in", shedIndex >= 0)
        assertTrue("Teleport must execute", teleportIndex >= 0)
        assertTrue(
            "Crowd Diet shedding must complete before teleport executes: $events",
            shedIndex < teleportIndex,
        )
    }

    @Test
    fun plannerLeavesUnnamedAttachmentWithoutPointLabelBlankAndDisconnectedRestoreUsesTypedReason() = runTest {
        val unnamedId = UUID.fromString("11111111-0000-4000-8000-000000000099")
        val report = AvatarComplexityReport(
            avatarId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
            localId = 100L,
            score = 120_000,
            attachmentCount = 1,
            triangleEstimate = 50_000,
            isJellyDoll = false,
            attachments = listOf(
                AttachmentComplexity(
                    localId = 9L,
                    fullId = unnamedId,
                    attachItemId = unnamedId,
                    attachmentPoint = 0,
                    displayName = "   ",
                    score = 50_000,
                    triangleEstimate = 40_000,
                    isMesh = true,
                ),
            ),
        )

        val plan = CrowdDietPlanner.buildPlan(
            preset = CrowdDietPreset.UNDER_80K_ARC,
            complexityReport = report,
            scriptReport = null,
        )
        assertEquals(1, plan.allRankedCandidates.size)
        assertEquals("", plan.allRankedCandidates.single().name)
        assertTrue(plan.candidatesToShed.isEmpty())

        val gateway = FakeCrowdDietGateway()
        val controller = CrowdDietController(gateway)
        val started = controller.startCrowdDiet(CrowdDietPreset.UNDER_80K_ARC, sampleComplexityReport(), null)
        assertTrue(started.started)

        gateway.connected = false
        val restoreResult = controller.restoreOutfit()
        assertEquals(TryOnRevertFailureReason.NOT_CONNECTED, restoreResult.failureReason)
        assertNull(restoreResult.failureMessage)
        assertFalse(restoreResult.isFullRevert)
    }

    @Test
    fun partialRestoreOnSharedAttachmentPointRemovesRestoredItemAndRetainsBlockedItem() = runTest {
        val blockedId = UUID.fromString("22222222-0000-4000-8000-000000000001")
        val unlockedId = UUID.fromString("22222222-0000-4000-8000-000000000002")

        val complexity = AvatarComplexityReport(
            avatarId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
            localId = 100L,
            score = 135_000,
            attachmentCount = 2,
            triangleEstimate = 65_000,
            isJellyDoll = false,
            attachments = listOf(
                AttachmentComplexity(
                    localId = 11L,
                    fullId = blockedId,
                    attachItemId = blockedId,
                    attachmentPoint = POINT_SPINE,
                    displayName = "Locked Cape",
                    score = 45_000,
                    triangleEstimate = 40_000,
                    isMesh = true,
                ),
                AttachmentComplexity(
                    localId = 12L,
                    fullId = unlockedId,
                    attachItemId = unlockedId,
                    attachmentPoint = POINT_SPINE,
                    displayName = "Unlocked Wings",
                    score = 35_000,
                    triangleEstimate = 25_000,
                    isMesh = true,
                ),
            ),
        )
        val scripts = AttachmentResourcesReport(
            summary = ScriptResourceSummary(
                usedMemoryBytes = 3_000_000L,
                availableMemoryBytes = 10_000_000L,
                usedUrls = 3,
                availableUrls = 20,
            ),
            attachments = listOf(
                AttachmentScriptEntry(
                    objectId = blockedId,
                    name = "Locked Cape",
                    attachmentPoint = "Spine",
                    memoryBytes = 600_000L,
                    urls = 1,
                ),
                AttachmentScriptEntry(
                    objectId = unlockedId,
                    name = "Unlocked Wings",
                    attachmentPoint = "Spine",
                    memoryBytes = 2_400_000L,
                    urls = 2,
                ),
            ),
        )

        val gateway = FakeCrowdDietGateway()
        val controller = CrowdDietController(gateway)
        val started = controller.startCrowdDiet(CrowdDietPreset.UNDER_80K_ARC, complexity, scripts)
        assertTrue(started.started)
        assertEquals(2, controller.state.value.shedCount)
        assertEquals(setOf(blockedId, unlockedId), controller.state.value.shedItemIds)
        assertEquals(80_000, controller.state.value.estimatedArcSaved)
        assertEquals(3_000_000L, controller.state.value.estimatedScriptMemorySavedBytes)

        gateway.nextRestoreResult = TryOnRevertResult(
            restoredAttachmentCount = 1,
            blockedSlots = listOf(
                TryOnBlockedSlot(
                    slotLabel = "Spine",
                    reason = "Attaching from #RLV/LockedGear is restricted by RLVa",
                    pointId = POINT_SPINE,
                    itemId = blockedId,
                ),
            ),
        )
        val partialRestore = controller.restoreOutfit()
        assertFalse(partialRestore.isFullRevert)
        assertTrue(partialRestore.isPartialRevert)
        assertEquals(setOf(blockedId, unlockedId), gateway.lastRestoreAttachmentIds)

        val stateAfterPartial = controller.state.value
        assertTrue(stateAfterPartial.active)
        assertEquals(1, stateAfterPartial.shedCount)
        assertEquals(listOf(blockedId), stateAfterPartial.shedItems.map { it.itemId })
        assertEquals(setOf(blockedId), stateAfterPartial.shedItemIds)
        assertEquals(45_000, stateAfterPartial.estimatedArcSaved)
        assertEquals(600_000L, stateAfterPartial.estimatedScriptMemorySavedBytes)
        assertTrue(stateAfterPartial.lastNoticeIsError)

        // Retrying restore only requests the remaining blocked item.
        gateway.nextRestoreResult = TryOnRevertResult(restoredAttachmentCount = 1)
        val retryRestore = controller.restoreOutfit()
        assertTrue(retryRestore.isFullRevert)
        assertEquals(setOf(blockedId), gateway.lastRestoreAttachmentIds)
        assertFalse(controller.state.value.active)
    }

    @Test
    fun partialRestoreFallsBackToPointMatchingWhenBlockedSlotOmitsItemId() = runTest {
        val firstSpineId = UUID.fromString("33333333-0000-4000-8000-000000000001")
        val secondSpineId = UUID.fromString("33333333-0000-4000-8000-000000000002")
        val skullId = UUID.fromString("33333333-0000-4000-8000-000000000003")

        val complexity = AvatarComplexityReport(
            avatarId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
            localId = 100L,
            score = 170_000,
            attachmentCount = 3,
            triangleEstimate = 90_000,
            isJellyDoll = false,
            attachments = listOf(
                AttachmentComplexity(
                    localId = 21L,
                    fullId = firstSpineId,
                    attachItemId = firstSpineId,
                    attachmentPoint = POINT_SPINE,
                    displayName = "Spine Wings",
                    score = 45_000,
                    triangleEstimate = 40_000,
                    isMesh = true,
                ),
                AttachmentComplexity(
                    localId = 22L,
                    fullId = secondSpineId,
                    attachItemId = secondSpineId,
                    attachmentPoint = POINT_SPINE,
                    displayName = "Spine Cape",
                    score = 35_000,
                    triangleEstimate = 30_000,
                    isMesh = true,
                ),
                AttachmentComplexity(
                    localId = 23L,
                    fullId = skullId,
                    attachItemId = skullId,
                    attachmentPoint = POINT_SKULL,
                    displayName = "Flexi Hair",
                    score = 25_000,
                    triangleEstimate = 20_000,
                    isMesh = true,
                ),
            ),
        )
        val scripts = AttachmentResourcesReport(
            summary = ScriptResourceSummary(
                usedMemoryBytes = 3_000_000L,
                availableMemoryBytes = 10_000_000L,
                usedUrls = 3,
                availableUrls = 20,
            ),
            attachments = listOf(
                AttachmentScriptEntry(
                    objectId = firstSpineId,
                    name = "Spine Wings",
                    attachmentPoint = "Spine",
                    memoryBytes = 600_000L,
                    urls = 1,
                ),
                AttachmentScriptEntry(
                    objectId = secondSpineId,
                    name = "Spine Cape",
                    attachmentPoint = "Spine",
                    memoryBytes = 1_400_000L,
                    urls = 1,
                ),
                AttachmentScriptEntry(
                    objectId = skullId,
                    name = "Flexi Hair",
                    attachmentPoint = "Skull",
                    memoryBytes = 1_000_000L,
                    urls = 1,
                ),
            ),
        )

        val gateway = FakeCrowdDietGateway()
        val controller = CrowdDietController(gateway)
        val started = controller.startCrowdDiet(CrowdDietPreset.UNDER_80K_ARC, complexity, scripts)
        assertTrue(started.started)
        assertEquals(setOf(firstSpineId, secondSpineId, skullId), controller.state.value.shedItemIds)

        gateway.nextRestoreResult = TryOnRevertResult(
            restoredAttachmentCount = 1,
            blockedSlots = listOf(
                TryOnBlockedSlot(
                    slotLabel = "Spine",
                    reason = "RLVa @attach=n",
                    pointId = POINT_SPINE,
                ),
            ),
        )
        val partialRestore = controller.restoreOutfit()
        assertFalse(partialRestore.isFullRevert)

        val stateAfterPartial = controller.state.value
        assertTrue(stateAfterPartial.active)
        assertEquals(2, stateAfterPartial.shedCount)
        assertEquals(setOf(firstSpineId, secondSpineId), stateAfterPartial.shedItemIds)
        assertEquals(80_000, stateAfterPartial.estimatedArcSaved)
        assertEquals(2_000_000L, stateAfterPartial.estimatedScriptMemorySavedBytes)
    }

    @Test
    fun partialCapSkippedRestoreRetainsOnlySkippedShedItemsAndShowsAttachmentLimitNotice() = runTest {
        val complexity = sampleComplexityReport()
        val wingsId = requireNotNull(complexity.attachments[0].attachItemId)
        val hairId = requireNotNull(complexity.attachments[1].attachItemId)
        val gateway = FakeCrowdDietGateway()
        val controller = CrowdDietController(gateway)

        val started = controller.startCrowdDiet(CrowdDietPreset.UNDER_80K_ARC, complexity)
        assertTrue(started.started)
        assertEquals(setOf(wingsId, hairId), controller.state.value.shedItemIds)

        val limitMsg = "Attachment limit reached (38 / 38). Skipped 1 attachment."
        gateway.nextRestoreResult = TryOnRevertResult(
            restoredAttachmentCount = 1,
            skippedAttachmentIds = setOf(hairId),
            attachmentLimitMessage = limitMsg,
        )
        val partialRestore = controller.restoreOutfit()
        assertFalse(partialRestore.isFullRevert)
        assertTrue(partialRestore.isPartialRevert)

        val stateAfterPartial = controller.state.value
        assertTrue("Cap-skipped restore must keep Crowd Diet active", stateAfterPartial.active)
        assertEquals(setOf(hairId), stateAfterPartial.shedItemIds)
        assertEquals(1, stateAfterPartial.shedCount)
        assertTrue(stateAfterPartial.lastNoticeIsError)
        assertEquals(UiText.DynamicString(limitMsg), stateAfterPartial.lastNotice)

        gateway.nextRestoreResult = TryOnRevertResult(restoredAttachmentCount = 1)
        val retryRestore = controller.restoreOutfit()
        assertTrue(retryRestore.isFullRevert)
        assertEquals(setOf(hairId), gateway.lastRestoreAttachmentIds)
        assertFalse(controller.state.value.active)
        assertTrue(controller.state.value.shedItems.isEmpty())
        assertFalse(controller.state.value.lastNoticeIsError)
    }

    @Test
    fun zeroFitCapSkipRetainsAllShedItemsAndCofSyncFailurePreservesPriority() = runTest {
        val complexity = sampleComplexityReport()
        val wingsId = requireNotNull(complexity.attachments[0].attachItemId)
        val hairId = requireNotNull(complexity.attachments[1].attachItemId)
        val gateway = FakeCrowdDietGateway()
        val controller = CrowdDietController(gateway)

        assertTrue(controller.startCrowdDiet(CrowdDietPreset.UNDER_80K_ARC, complexity).started)

        val zeroFitMsg = "Attachment limit reached (38 / 38). Detach an item before adding more attachments."
        gateway.nextRestoreResult = TryOnRevertResult(
            restoredAttachmentCount = 0,
            skippedAttachmentIds = setOf(wingsId, hairId),
            attachmentLimitMessage = zeroFitMsg,
        )
        val zeroFit = controller.restoreOutfit()
        assertFalse(zeroFit.isFullRevert)
        assertTrue(zeroFit.isPartialRevert)
        assertTrue(controller.state.value.active)
        assertEquals(setOf(wingsId, hairId), controller.state.value.shedItemIds)
        assertEquals(UiText.DynamicString(zeroFitMsg), controller.state.value.lastNotice)
        assertTrue(controller.state.value.lastNoticeIsError)

        // When both cap overflow and COF_SYNC_FAILED occur, COF_SYNC_FAILED takes priority and must not prune shedItems.
        gateway.nextRestoreResult = TryOnRevertResult(
            restoredAttachmentCount = 1,
            skippedAttachmentIds = setOf(hairId),
            attachmentLimitMessage = "Attachment limit reached (38 / 38). Skipped 1 attachment.",
            failureReason = TryOnRevertFailureReason.COF_SYNC_FAILED,
            failureMessage = "Failed to update Current Outfit folder while reverting try-on changes.",
        )
        val cofFailed = controller.restoreOutfit()
        assertFalse(cofFailed.isFullRevert)
        assertFalse(cofFailed.isPartialRevert)
        assertTrue(controller.state.value.active)
        assertEquals(setOf(wingsId, hairId), controller.state.value.shedItemIds)
        assertEquals(
            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_REVERT_COF_SYNC_FAILED)),
            controller.state.value.lastNotice,
        )
        assertTrue(controller.state.value.lastNoticeIsError)
    }

    @Test
    fun restoreOutfitBlocksWhileTryOnIsActiveAndPreservesShedItems() = runTest {
        val wingsId = UUID.fromString("11111111-0000-4000-8000-000000000001")
        val hairId = UUID.fromString("11111111-0000-4000-8000-000000000002")
        val complexity = sampleComplexityReport(wingsId = wingsId, hairId = hairId)
        val gateway = FakeCrowdDietGateway().apply {
            currentComplexity = complexity
        }
        val controller = CrowdDietController(gateway)

        val started = controller.startCrowdDiet(CrowdDietPreset.UNDER_80K_ARC, complexity)
        assertTrue(started.started)
        val beforeRestore = controller.state.value
        assertTrue(beforeRestore.active)
        assertEquals(setOf(wingsId, hairId), beforeRestore.shedItemIds)

        // While a Try-On session is active, restoreOutfit must refuse and keep shedItems intact.
        gateway.tryOnActive = true
        val blocked = controller.restoreOutfit()
        assertFalse(blocked.isFullRevert)
        assertFalse(blocked.isPartialRevert)
        assertNotNull(blocked.failureMessage)
        assertNull("restoreShedAttachments must not be called while Try-On is active", gateway.lastRestoreSnapshot)
        assertNull(gateway.lastRestoreAttachmentIds)

        val stateWhileBlocked = controller.state.value
        assertTrue(stateWhileBlocked.active)
        assertEquals(beforeRestore.shedItems, stateWhileBlocked.shedItems)
        assertEquals(beforeRestore.shedItemIds, stateWhileBlocked.shedItemIds)
        assertEquals(beforeRestore.baseline, stateWhileBlocked.baseline)
        assertTrue(stateWhileBlocked.lastNoticeIsError)
        assertNotNull(stateWhileBlocked.lastNotice)

        // Once Try-On ends, restoreOutfit succeeds normally and restores all shed items.
        gateway.tryOnActive = false
        val restored = controller.restoreOutfit()
        assertTrue(restored.isFullRevert)
        assertEquals(setOf(wingsId, hairId), gateway.lastRestoreAttachmentIds)
        assertFalse(controller.state.value.active)
        assertTrue(controller.state.value.shedItems.isEmpty())
    }
}
