package app.linkpoint.viewer

import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.scene.StudioPlanPersistedManifestRef
import app.linkpoint.core.scene.StudioPlanPreflightBlocker
import app.linkpoint.core.scene.StudioPlanPreflightResult
import app.linkpoint.core.scene.StudioPlanRezFailureReason
import app.linkpoint.core.scene.StudioPlanRezInterruptionReason
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.viewer.data.OfflineOutboxItemStatus
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.OfflineOutboxSyncCoordinator
import app.linkpoint.viewer.data.OfflineOutboxSyncFailureCode
import app.linkpoint.viewer.data.OfflineOutboxSyncGateway
import app.linkpoint.viewer.data.StudioBuildSyncGatewayResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class StudioBuildOutboxGatewayMappingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newAesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun completedOutcomeWithAnyLinksetWarningMapsToBuildLinksetWarningsFailure() {
        val clean = StudioPlanRezOutcome.Completed(
            rezzedCount = 3,
            linked = true,
            uploadedTexturesCount = 0,
            localIds = listOf(1L, 2L, 3L),
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Completed,
            mapStudioPlanRezOutcomeToGatewayResult(clean),
        )

        val unconfirmedLink = clean.copy(unconfirmedLinksetCount = 1)
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS),
            mapStudioPlanRezOutcomeToGatewayResult(unconfirmedLink),
        )

        val skippedLink = clean.copy(skippedLinksetCount = 1)
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS),
            mapStudioPlanRezOutcomeToGatewayResult(skippedLink),
        )

        val unconfirmedDelink = clean.copy(unconfirmedDelinkCount = 1)
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS),
            mapStudioPlanRezOutcomeToGatewayResult(unconfirmedDelink),
        )
    }

    @Test
    fun outboxCoordinatorRetainsFailedItemWhenCompletedOutcomeHasLinksetWarnings() = runTest {
        val rootDir = File(tempFolder.root, "outbox_warn")
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { newAesKey() })
        val scope = "agni_builder"
        val stagedFile = File(rootDir, "workshop.pfs").apply {
            parentFile?.mkdirs()
            writeText("pfs-bytes")
        }
        val item = (
            store.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-link-warn",
                projectName = "Workshop",
                pfsFilePath = stagedFile.absolutePath,
                targetRegionName = "Ahern",
            ) as OfflineOutboxResult.Ok
            ).value

        val warningOutcome = StudioPlanRezOutcome.Completed(
            rezzedCount = 2,
            linked = false,
            uploadedTexturesCount = 0,
            localIds = listOf(10L, 11L),
            unconfirmedLinksetCount = 1,
        )
        val gateway = object : OfflineOutboxSyncGateway {
            override fun isConnected(): Boolean = true
            override fun currentAccountScope(): String = scope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult = SessionActionResult.Executed
            override suspend fun createNotecard(title: String, description: String, bodyText: String) = Unit
            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult = OutfitActionResult.Success()
            override suspend fun syncStudioBuild(
                payload: OfflineOutboxPayload.DeferredStudioBuildSync,
            ): StudioBuildSyncGatewayResult = mapStudioPlanRezOutcomeToGatewayResult(warningOutcome)
        }

        val report = OfflineOutboxSyncCoordinator(store, gateway).syncApproved(scope, setOf(item.id))
        assertEquals(0, report.succeededCount)
        assertEquals(1, report.failedCount)
        assertEquals(listOf(OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS), report.failureCodes)

        val remaining = store.loadItems(scope).single()
        assertEquals(OfflineOutboxItemStatus.FAILED, remaining.status)
        assertEquals(OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS, remaining.lastErrorCode)
    }

    @Test
    fun mapsInPlaceUpdateApprovalBlockerAndPreservesPersistedManifestAcrossNonCleanOutcomes() {
        val persisted = StudioPlanPersistedManifestRef(
            projectId = "isolated-proj-42",
            provenanceToken = "tok-abc-42",
        )

        val inPlaceBlocked = StudioPlanRezOutcome.Blocked(
            preflight = StudioPlanPreflightResult(
                canCreateObjects = true,
                remainingPrims = 90,
                requiredPrims = 1,
                parcelName = "Sandbox",
                blockers = listOf(StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired(updateCount = 2)),
            ),
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_IN_PLACE_UPDATE_APPROVAL_REQUIRED),
            mapStudioPlanRezOutcomeToGatewayResult(inPlaceBlocked),
        )

        val linksetWarningWithManifest = StudioPlanRezOutcome.Completed(
            rezzedCount = 2,
            linked = false,
            uploadedTexturesCount = 0,
            localIds = listOf(1L, 2L),
            unconfirmedLinksetCount = 1,
            persistedManifest = persisted,
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(
                code = OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS,
                persistedProjectId = "isolated-proj-42",
                persistedManifestProvenanceToken = "tok-abc-42",
            ),
            mapStudioPlanRezOutcomeToGatewayResult(linksetWarningWithManifest),
        )

        val interrupted = StudioPlanRezOutcome.Interrupted(
            rezzedCount = 1,
            localIds = listOf(1L),
            interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
            persistedManifest = persisted,
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(
                code = OfflineOutboxSyncFailureCode.BUILD_SYNC_INTERRUPTED,
                persistedProjectId = "isolated-proj-42",
                persistedManifestProvenanceToken = "tok-abc-42",
            ),
            mapStudioPlanRezOutcomeToGatewayResult(interrupted),
        )

        val cancelled = StudioPlanRezOutcome.Cancelled(
            rezzedCount = 1,
            localIds = listOf(1L),
            persistedManifest = persisted,
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(
                code = OfflineOutboxSyncFailureCode.BUILD_SYNC_INTERRUPTED,
                persistedProjectId = "isolated-proj-42",
                persistedManifestProvenanceToken = "tok-abc-42",
            ),
            mapStudioPlanRezOutcomeToGatewayResult(cancelled),
        )

        val failed = StudioPlanRezOutcome.Failed(
            rezzedCount = 1,
            localIds = listOf(1L),
            failureReason = StudioPlanRezFailureReason.UnexpectedError,
            persistedManifest = persisted,
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(
                code = OfflineOutboxSyncFailureCode.SYNC_FAILED,
                persistedProjectId = "isolated-proj-42",
                persistedManifestProvenanceToken = "tok-abc-42",
            ),
            mapStudioPlanRezOutcomeToGatewayResult(failed),
        )
    }

    @Test
    fun mapsStructuralLinksetPreflightBlockersAndPreservesApprovalPrecedence() {
        val limitBlocked = StudioPlanRezOutcome.Blocked(
            preflight = StudioPlanPreflightResult(
                canCreateObjects = true,
                remainingPrims = 500,
                requiredPrims = 256,
                parcelName = "Sandbox",
                blockers = listOf(
                    StudioPlanPreflightBlocker.LinksetLimitExceeded(primCount = 256, maxPrims = 255),
                ),
            ),
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(
                code = OfflineOutboxSyncFailureCode.BUILD_LINKSET_LIMIT_EXCEEDED,
            ),
            mapStudioPlanRezOutcomeToGatewayResult(limitBlocked),
        )
        assertEquals(
            OfflineOutboxSyncFailureCode.BUILD_LINKSET_LIMIT_EXCEEDED,
            mapStudioPlanPreflightBlockersToFailureCode(limitBlocked.preflight.blockers),
        )

        val distanceBlocked = StudioPlanRezOutcome.Blocked(
            preflight = StudioPlanPreflightResult(
                canCreateObjects = true,
                remainingPrims = 500,
                requiredPrims = 2,
                parcelName = "Sandbox",
                blockers = listOf(
                    StudioPlanPreflightBlocker.LinksetDistanceExceeded(maxDistanceMeters = 62.5f, maxAllowedMeters = 54f),
                ),
            ),
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(
                code = OfflineOutboxSyncFailureCode.BUILD_LINKSET_DISTANCE_EXCEEDED,
            ),
            mapStudioPlanRezOutcomeToGatewayResult(distanceBlocked),
        )
        assertEquals(
            OfflineOutboxSyncFailureCode.BUILD_LINKSET_DISTANCE_EXCEEDED,
            mapStudioPlanPreflightBlockersToFailureCode(distanceBlocked.preflight.blockers),
        )

        val feeAndLimitBlocked = StudioPlanRezOutcome.Blocked(
            preflight = StudioPlanPreflightResult(
                canCreateObjects = true,
                remainingPrims = 500,
                requiredPrims = 256,
                parcelName = "Sandbox",
                blockers = listOf(
                    StudioPlanPreflightBlocker.LinksetLimitExceeded(primCount = 256, maxPrims = 255),
                    StudioPlanPreflightBlocker.UploadFeeApprovalRequired(
                        quotedUploadFeeLinden = 40,
                        approvedUploadFeeLinden = 10,
                    ),
                ),
            ),
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(
                code = OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED,
                quotedUploadFeeLinden = 40,
            ),
            mapStudioPlanRezOutcomeToGatewayResult(feeAndLimitBlocked),
        )

        val parcelBlocked = StudioPlanRezOutcome.Blocked(
            preflight = StudioPlanPreflightResult(
                canCreateObjects = false,
                remainingPrims = 10,
                requiredPrims = 2,
                parcelName = "Sandbox",
                blockers = listOf(StudioPlanPreflightBlocker.ParcelCreateDenied),
            ),
        )
        assertEquals(
            StudioBuildSyncGatewayResult.Failed(
                code = OfflineOutboxSyncFailureCode.BUILD_PREFLIGHT_BLOCKED,
            ),
            mapStudioPlanRezOutcomeToGatewayResult(parcelBlocked),
        )
        assertEquals(
            OfflineOutboxSyncFailureCode.BUILD_PREFLIGHT_BLOCKED,
            mapStudioPlanPreflightBlockersToFailureCode(parcelBlocked.preflight.blockers),
        )
    }
}
