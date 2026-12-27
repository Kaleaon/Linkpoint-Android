package app.linkpoint.viewer

import app.linkpoint.core.scene.StudioPlanPreflightResult
import app.linkpoint.core.scene.StudioPlanRezFailureReason
import app.linkpoint.core.scene.StudioPlanRezInterruptionReason
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.viewer.data.OfflineOutboxSyncFailureCode
import app.linkpoint.viewer.data.StudioBuildSyncGatewayResult
import org.junit.Assert.assertEquals
import org.junit.Test

class StudioBuildOutboxOutcomeMappingTest {

    @Test
    fun completedWithoutWarningsMapsToGatewayCompleted() {
        val outcome = StudioPlanRezOutcome.Completed(
            rezzedCount = 2,
            linked = true,
            uploadedTexturesCount = 0,
            localIds = listOf(10L, 11L),
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Completed,
            mapStudioPlanRezOutcomeToGatewayResult(outcome),
        )
    }

    @Test
    fun completedWithAnyLinksetWarningMapsToBuildLinksetWarningFailure() {
        val warningOutcomes = listOf(
            StudioPlanRezOutcome.Completed(
                rezzedCount = 2,
                linked = false,
                uploadedTexturesCount = 0,
                localIds = listOf(10L, 11L),
                unconfirmedLinksetCount = 1,
            ),
            StudioPlanRezOutcome.Completed(
                rezzedCount = 2,
                linked = false,
                uploadedTexturesCount = 0,
                localIds = listOf(10L, 11L),
                skippedLinksetCount = 1,
            ),
            StudioPlanRezOutcome.Completed(
                rezzedCount = 2,
                linked = true,
                uploadedTexturesCount = 0,
                localIds = listOf(10L, 11L),
                unconfirmedDelinkCount = 1,
            ),
        )
        for (outcome in warningOutcomes) {
            assertEquals(
                StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNING),
                mapStudioPlanRezOutcomeToGatewayResult(outcome),
            )
        }
    }

    @Test
    fun nonCompletedOutcomesMapToExpectedTypedFailureCodes() {
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_PREFLIGHT_BLOCKED),
            mapStudioPlanRezOutcomeToGatewayResult(
                StudioPlanRezOutcome.Blocked(
                    StudioPlanPreflightResult(
                        parcelName = "Sandbox",
                        canCreateObjects = false,
                        remainingPrims = 0,
                        requiredPrims = 1,
                        blockers = emptyList(),
                    ),
                ),
            ),
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_CONFLICT_DETECTED),
            mapStudioPlanRezOutcomeToGatewayResult(
                StudioPlanRezOutcome.ConflictDetected(
                    conflicts = emptyList(),
                    pendingNewCount = 0,
                    pendingUpdateCount = 0,
                    unchangedCount = 0,
                ),
            ),
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_SYNC_INTERRUPTED),
            mapStudioPlanRezOutcomeToGatewayResult(
                StudioPlanRezOutcome.Interrupted(
                    rezzedCount = 0,
                    localIds = emptyList(),
                    interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                ),
            ),
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_SYNC_INTERRUPTED),
            mapStudioPlanRezOutcomeToGatewayResult(
                StudioPlanRezOutcome.Cancelled(rezzedCount = 0, localIds = emptyList()),
            ),
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.SYNC_FAILED),
            mapStudioPlanRezOutcomeToGatewayResult(
                StudioPlanRezOutcome.Failed(
                    rezzedCount = 0,
                    localIds = emptyList(),
                    failureReason = StudioPlanRezFailureReason.UnexpectedError,
                ),
            ),
        )
    }
}
