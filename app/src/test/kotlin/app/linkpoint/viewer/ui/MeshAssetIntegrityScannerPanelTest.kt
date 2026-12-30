package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.MeshAnomalyType
import app.linkpoint.core.diagnostics.MeshAssetDiagnosticReport
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
class MeshAssetIntegrityScannerPanelTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun makeReport(
        index: Int,
        flagged: Boolean = false,
        bindShapeDeterminant: Float? = null,
        negativeInverseBindJoints: List<String> = emptyList(),
    ): MeshAssetDiagnosticReport = MeshAssetDiagnosticReport(
        assetId = "asset-${index.toString().padStart(2, '0')}",
        name = "Mesh Asset $index",
        sourceKind = MeshAssetSourceKind.LLMESH,
        lod = "HIGH",
        bindShapeDeterminant = bindShapeDeterminant,
        negativeInverseBindJoints = negativeInverseBindJoints,
        totalVertices = 128,
        totalTriangles = 64,
        faceReports = emptyList(),
        anomalies = if (flagged) listOf(MeshAnomalyType.REVERSED_NORMALS) else emptyList(),
        summaryMessage = if (flagged) "Reversed normals detected" else "Geometry healthy",
    )

    private fun makeSummary(
        reports: List<MeshAssetDiagnosticReport>,
        timestampMs: Long = 1_700_000_000_000L,
    ): SceneMeshScanSummary {
        val flagged = reports.count { !it.isHealthy }
        val healthy = reports.size - flagged
        return SceneMeshScanSummary(
            timestampMs = timestampMs,
            totalAssetsScanned = reports.size,
            healthyCount = healthy,
            flaggedCount = flagged,
            reversedNormalsCount = reports.count { it.hasReversedNormals },
            invertedUvsCount = reports.count { it.hasInvertedUvs },
            negativeScalingCount = reports.count { it.hasNegativeScaling },
            reports = reports,
        )
    }

    @Test
    fun asyncScanShowsProgressIndicatorAndPublishesResultsWhenDispatcherCompletes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val testDispatcher = StandardTestDispatcher()
        val notices = mutableListOf<String>()
        var scanCalls = 0
        val summary = makeSummary(listOf(makeReport(0, flagged = true)))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MeshAssetIntegrityScannerPanelContent(
                        host = app.host,
                        onStatusNotice = { notices += it },
                        scanDispatcher = testDispatcher,
                        scanMeshes = { _, _ ->
                            scanCalls += 1
                            summary
                        },
                    )
                }
            }
        }

        composeRule.mainClock.autoAdvance = false
        try {
            val _ = composeRule.onNodeWithTag("mesh_diag_scan_button").performClick()
            composeRule.mainClock.advanceTimeByFrame()

            assertEquals("Scan work must not run synchronously on the main thread", 0, scanCalls)
            val _ = composeRule.onNodeWithTag("mesh_diag_scanning_indicator").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("mesh_diag_scan_button").assertIsNotEnabled()
            composeRule.onNodeWithTag("mesh_diag_summary_box").assertDoesNotExist()

            testDispatcher.scheduler.advanceUntilIdle()
            composeRule.mainClock.advanceTimeByFrame()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.waitForIdle()

        assertEquals(1, scanCalls)
        composeRule.onNodeWithTag("mesh_diag_scanning_indicator").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("mesh_diag_scan_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("mesh_diag_summary_box").assertExists()
        assertEquals(1, notices.size)
        assertTrue(notices.single().contains("1"))
    }

    @Test
    fun togglingPrimsChipWhileScanningCancelsStaleRunAndDisplaysLatestScope() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val testDispatcher = StandardTestDispatcher()
        val executedScopes = mutableListOf<Boolean>()
        val fullSceneSummary = makeSummary(
            listOf(makeReport(0, flagged = true).copy(assetId = "full-scene-asset", name = "Full Scene Asset")),
            timestampMs = 100L,
        )
        val meshesOnlySummary = makeSummary(
            listOf(makeReport(1, flagged = false).copy(assetId = "meshes-only-asset", name = "Meshes Only Asset")),
            timestampMs = 200L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MeshAssetIntegrityScannerPanelContent(
                        host = app.host,
                        scanDispatcher = testDispatcher,
                        scanMeshes = { includePrims, _ ->
                            executedScopes += includePrims
                            if (includePrims) fullSceneSummary else meshesOnlySummary
                        },
                    )
                }
            }
        }

        composeRule.mainClock.autoAdvance = false
        try {
            val _ = composeRule.onNodeWithTag("mesh_diag_scan_button").performClick()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("mesh_diag_scanning_indicator").assertExists()

            // Toggle scope before the initial scan executes on the background dispatcher.
            val _ = composeRule.onNodeWithTag("mesh_diag_include_prims_chip").performClick()
            composeRule.mainClock.advanceTimeByFrame()

            testDispatcher.scheduler.advanceUntilIdle()
            composeRule.mainClock.advanceTimeByFrame()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.waitForIdle()

        assertEquals(listOf(false), executedScopes)
        val _ = composeRule.onNodeWithTag("mesh_diag_asset_meshes-only-asset").assertExists()
        composeRule.onNodeWithTag("mesh_diag_asset_full-scene-asset").assertDoesNotExist()
    }

    @Test
    fun pagedResultsRevealNextBatchOrAllAndResetOnFilterOrRescan() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val testDispatcher = StandardTestDispatcher()
        val sixtyReports = List(60) { idx -> makeReport(idx, flagged = idx < 40) }
        val summary = makeSummary(sixtyReports)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MeshAssetIntegrityScannerPanelContent(
                        host = app.host,
                        scanDispatcher = testDispatcher,
                        scanMeshes = { _, _ -> summary },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("mesh_diag_scan_button").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("mesh_diag_pagination_count")
            .assertTextContains("Showing 25 of 60 matching assets")
        val _ = composeRule.onNodeWithTag("mesh_diag_asset_asset-00").assertExists()
        val _ = composeRule.onNodeWithTag("mesh_diag_asset_asset-24").assertExists()
        composeRule.onNodeWithTag("mesh_diag_asset_asset-25").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("mesh_diag_show_more_button").assertExists()
        val _ = composeRule.onNodeWithTag("mesh_diag_show_all_button").assertExists()

        val _ = composeRule.onNodeWithTag("mesh_diag_show_more_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("mesh_diag_pagination_count")
            .assertTextContains("Showing 50 of 60 matching assets")
        val _ = composeRule.onNodeWithTag("mesh_diag_asset_asset-49").assertExists()
        composeRule.onNodeWithTag("mesh_diag_asset_asset-50").assertDoesNotExist()
        composeRule.onNodeWithTag("mesh_diag_show_all_button").assertDoesNotExist()

        // Switching filter resets visible limit back to 25.
        val _ = composeRule.onNodeWithTag("mesh_diag_filter_flagged").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("mesh_diag_pagination_count")
            .assertTextContains("Showing 25 of 40 matching assets")
        composeRule.onNodeWithTag("mesh_diag_asset_asset-25").assertDoesNotExist()

        // Switch back to All and expand all 60 items.
        val _ = composeRule.onNodeWithTag("mesh_diag_filter_all").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("mesh_diag_show_all_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("mesh_diag_pagination_count")
            .assertTextContains("Showing 60 of 60 matching assets")
        val _ = composeRule.onNodeWithTag("mesh_diag_asset_asset-59").assertExists()
        composeRule.onNodeWithTag("mesh_diag_show_more_button").assertDoesNotExist()

        // Toggling scope triggers a rescan that resets visible limit back to 25.
        val _ = composeRule.onNodeWithTag("mesh_diag_include_prims_chip").performScrollTo().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("mesh_diag_pagination_count")
            .assertTextContains("Showing 25 of 60 matching assets")
        composeRule.onNodeWithTag("mesh_diag_asset_asset-25").assertDoesNotExist()
    }

    @Test
    fun uploadExceptionIsCaughtAndReportedViaStatusNoticeWhileKeepingPanelResponsive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val testDispatcher = StandardTestDispatcher()
        val notices = mutableListOf<String>()
        val summary = makeSummary(listOf(makeReport(0, flagged = true)))
        app.host.bugReporter.setUploadEndpoint("https://bugs.example.invalid/ingest")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MeshAssetIntegrityScannerPanelContent(
                        host = app.host,
                        onStatusNotice = { notices += it },
                        scanDispatcher = testDispatcher,
                        scanMeshes = { _, _ -> summary },
                        uploadReportById = { throw IllegalStateException("endpoint unreachable") },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("mesh_diag_scan_button").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("mesh_diag_send_endpoint_button").performScrollTo().performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        assertEquals(
            "Failed to send 3D mesh report: endpoint unreachable",
            notices.last(),
        )
        val _ = composeRule.onNodeWithTag("mesh_diag_send_endpoint_button").assertIsEnabled()
    }

    @Test
    fun copyReportRunsOffMainThreadAndExpandedMetadataUsesLocalizedLabels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val testDispatcher = StandardTestDispatcher()
        val notices = mutableListOf<String>()
        var formatCalls = 0
        val report = makeReport(
            index = 0,
            flagged = true,
            bindShapeDeterminant = -1.25f,
            negativeInverseBindJoints = listOf("mPelvis", "mTorso"),
        )
        val summary = makeSummary(listOf(report))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MeshAssetIntegrityScannerPanelContent(
                        host = app.host,
                        onStatusNotice = { notices += it },
                        scanDispatcher = testDispatcher,
                        scanMeshes = { _, _ -> summary },
                        formatMarkdown = {
                            formatCalls += 1
                            "# Synthetic Markdown"
                        },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("mesh_diag_scan_button").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("mesh_diag_copy_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("Markdown formatting must not run synchronously on the main thread", 0, formatCalls)

        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()
        assertEquals(1, formatCalls)
        assertEquals("Copied 3D mesh diagnostic report to clipboard.", notices.last())

        val _ = composeRule.onNodeWithContentDescription("Metadata", substring = true).performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Bind-Shape Det: -1.250", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("Negative Inv-Bind Joints: mPelvis, mTorso", substring = true).assertExists()
    }

    @Test
    fun constrainedTierDefaultsPrimsChipOffAndScansMeshesOnly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val testDispatcher = StandardTestDispatcher()
        val executedScopes = mutableListOf<Boolean>()
        val summary = makeSummary(listOf(makeReport(0, flagged = false)))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MeshAssetIntegrityScannerPanelContent(
                        host = app.host,
                        isConstrainedTier = true,
                        scanDispatcher = testDispatcher,
                        scanMeshes = { includePrims, _ ->
                            executedScopes += includePrims
                            summary
                        },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("mesh_diag_include_prims_chip")
            .assertTextContains("Meshes Only")

        val _ = composeRule.onNodeWithTag("mesh_diag_scan_button").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        assertEquals(listOf(false), executedScopes)
    }

    @Test
    fun memoryTrimClearsCachedScanSummary() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val testDispatcher = StandardTestDispatcher()
        val summary = makeSummary(listOf(makeReport(0, flagged = true)))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MeshAssetIntegrityScannerPanelContent(
                        host = app.host,
                        scanDispatcher = testDispatcher,
                        scanMeshes = { _, _ -> summary },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("mesh_diag_scan_button").performClick()
        testDispatcher.scheduler.advanceUntilIdle()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("mesh_diag_summary_box").assertExists()

        app.host.trimMemory(MemoryTrimTier.NORMAL)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("mesh_diag_summary_box").assertDoesNotExist()
    }

    @Test
    fun panelDisposalCancelsInFlightScanCooperativelyWithoutEmittingNotices() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val executor = Executors.newSingleThreadExecutor()
        val bgDispatcher = executor.asCoroutineDispatcher()
        val scanStarted = CountDownLatch(1)
        val panelDisposed = CountDownLatch(1)
        val cancellationObserved = CountDownLatch(1)
        val sawCancelled = AtomicBoolean(false)
        val notices = mutableListOf<String>()
        var showPanel by mutableStateOf(true)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showPanel) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            MeshAssetIntegrityScannerPanelContent(
                                host = app.host,
                                onStatusNotice = { notices += it },
                                scanDispatcher = bgDispatcher,
                                scanMeshes = { _, isCancelled ->
                                    scanStarted.countDown()
                                    val _ = panelDisposed.await(5, TimeUnit.SECONDS)
                                    if (isCancelled()) {
                                        sawCancelled.set(true)
                                        cancellationObserved.countDown()
                                        throw CancellationException("cancelled by disposal")
                                    }
                                    makeSummary(emptyList())
                                },
                            )
                        }
                    }
                }
            }

            composeRule.mainClock.autoAdvance = false
            try {
                val _ = composeRule.onNodeWithTag("mesh_diag_scan_button").performClick()
                composeRule.mainClock.advanceTimeByFrame()
                assertTrue("Expected background scan to start", scanStarted.await(5, TimeUnit.SECONDS))

                showPanel = false
                composeRule.mainClock.advanceTimeByFrame()
                panelDisposed.countDown()

                assertTrue(
                    "Expected in-flight scan to observe cancellation on disposal",
                    cancellationObserved.await(5, TimeUnit.SECONDS),
                )
            } finally {
                panelDisposed.countDown()
                composeRule.mainClock.autoAdvance = true
            }
            composeRule.waitForIdle()
            assertTrue(sawCancelled.get())
            assertTrue("Cancelled scan must not emit status notices", notices.isEmpty())
        } finally {
            bgDispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun viewerHostScanLoaded3DMeshesAppliesConstrainedCapsAndCancellation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousTier = host._deviceTier.value
        val scene = host.session.scene
        val addedLocalIds = mutableListOf<Long>()
        val flaggedMeshId = UUID.randomUUID()
        try {
            val primCount = ViewerHost.MESH_SCAN_MAX_PRIMS_CONSTRAINED + 10
            for (i in 1..primCount) {
                val localId = 900_000L + i
                addedLocalIds += localId
                scene.putForTest(
                    SimObject(
                        localId = localId,
                        fullId = UUID.randomUUID(),
                        scale = Vec3(1f, 1f, 1f),
                    ),
                )
            }
            val flaggedLocalId = 999_999L
            addedLocalIds += flaggedLocalId
            scene.putForTest(
                SimObject(
                    localId = flaggedLocalId,
                    fullId = UUID.randomUUID(),
                    scale = Vec3(-1f, 1f, 1f),
                    sculpt = SculptInfo(flaggedMeshId, 5),
                ),
            )

            host._deviceTier.value = DeviceTier.CONSTRAINED
            val summary = host.scanLoaded3DMeshes(includePrimsAndAvatar = true)

            // 1 flagged mesh + 64 capped prims + 1 system avatar body = 66
            assertEquals(ViewerHost.MESH_SCAN_MAX_PRIMS_CONSTRAINED + 2, summary.totalAssetsScanned)
            assertTrue(summary.reports.size <= ViewerHost.MESH_SCAN_MAX_REPORTS_CONSTRAINED)
            assertEquals(flaggedMeshId.toString(), summary.reports.first().assetId)
            assertFalse(summary.reports.first().isHealthy)

            var caughtCancel = false
            try {
                val _ = host.scanLoaded3DMeshes(
                    includePrimsAndAvatar = true,
                    isCancelled = { true },
                )
            } catch (_: CancellationException) {
                caughtCancel = true
            }
            assertTrue("Expected ViewerHost.scanLoaded3DMeshes to abort when cancelled", caughtCancel)
        } finally {
            host._deviceTier.value = previousTier
            for (id in addedLocalIds) {
                val _ = scene.removeObjectLocal(id)
            }
        }
    }
}
