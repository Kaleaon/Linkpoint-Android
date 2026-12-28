package app.linkpoint.core.benchmark

import app.linkpoint.core.LiveLatencyBudgets
import app.linkpoint.core.LiveLatencyRecorder
import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

class DensePbrMaterialSetupTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun preloadedPbrBindingsCompleteWithZeroRuntimeUploads() = runBlocking {
        val tier = CanonicalWorkloads.tierById(CanonicalWorkloads.DENSE_PBR_ID)
        val existingIds = List(tier.pbrMaterialCount) { idx ->
            UUID.nameUUIDFromBytes("preloaded-mat-$idx".toByteArray(Charsets.UTF_8))
        }
        var uploadCalls = 0
        var commitCalls = 0

        val result =
            DensePbrMaterialSetup.prepare(
                expectedMaterialCount = tier.pbrMaterialCount,
                existingMaterialIds = existingIds,
                sampleTextureIds = emptyList(),
                targetObjectIds = emptyList(),
                failFastOnMissingBindings = true,
                uploadMaterial = { _, _ ->
                    uploadCalls++
                    UUID.randomUUID()
                },
                commitFaceMaterial = { _, _, _ ->
                    commitCalls++
                },
            )

        assertTrue("Expected preloaded bindings fast path", result.bindingsPreloaded)
        assertEquals(0, result.provisionedCount)
        assertEquals(0L, result.setupDurationNs)
        assertEquals(0, uploadCalls)
        assertEquals(0, commitCalls)
        assertEquals(existingIds, result.materialIds)
    }

    @Test
    fun failFastThrowsWhenLoadedDensePbrOarLacksBindings() = runBlocking {
        val tier = CanonicalWorkloads.tierById(CanonicalWorkloads.DENSE_PBR_ID)
        var uploadCalls = 0
        try {
            val _ =
                DensePbrMaterialSetup.prepare(
                    expectedMaterialCount = tier.pbrMaterialCount,
                    existingMaterialIds = emptyList(),
                    sampleTextureIds = emptyList(),
                    targetObjectIds = emptyList(),
                    failFastOnMissingBindings = true,
                    uploadMaterial = { _, _ ->
                        uploadCalls++
                        UUID.randomUUID()
                    },
                    commitFaceMaterial = { _, _, _ -> },
                )
            fail("Expected IllegalStateException when failFastOnMissingBindings=true and bindings are missing")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("lacks expected PBR material bindings"))
            assertEquals(0, uploadCalls)
        }
    }

    @Test
    fun provisioningRunsInIsolatedSetupPhaseOutsideViewerAssetAndAssetFetchTimers() = runBlocking {
        val tier = CanonicalWorkloads.tierById(CanonicalWorkloads.DENSE_PBR_ID)
        var fakeClockNs = 1_000_000_000L
        val uploadedNames = ArrayList<String>()
        val committedObjects = ArrayList<UUID>()
        val targetObjectIds = List(3) { idx ->
            UUID.nameUUIDFromBytes("dense-obj-$idx".toByteArray(Charsets.UTF_8))
        }
        val sampleTextures = List(tier.textureBudgetPerRegion) { idx ->
            UUID.nameUUIDFromBytes("dense-tex-$idx".toByteArray(Charsets.UTF_8))
        }

        val setupResult =
            DensePbrMaterialSetup.prepare(
                expectedMaterialCount = tier.pbrMaterialCount,
                existingMaterialIds = emptyList(),
                sampleTextureIds = sampleTextures,
                targetObjectIds = targetObjectIds,
                failFastOnMissingBindings = false,
                nanoTime = { fakeClockNs },
                awaitUploadCapabilities = {
                    fakeClockNs += 50_000_000L // 50 ms capability wait
                },
                uploadMaterial = { name, bytes ->
                    assertTrue("Encoded glTF material bytes must be non-empty", bytes.isNotEmpty())
                    val _ = uploadedNames.add(name)
                    fakeClockNs += 100_000_000L // 100 ms per upload
                    UUID.nameUUIDFromBytes("uploaded-$name".toByteArray(Charsets.UTF_8))
                },
                commitFaceMaterial = { objId, faces, _ ->
                    assertEquals(listOf(0), faces)
                    val _ = committedObjects.add(objId)
                    fakeClockNs += 25_000_000L // 25 ms per face edit
                },
            )

        assertFalse("Expected bindingsPreloaded=false when OAR had no bindings", setupResult.bindingsPreloaded)
        assertEquals(tier.pbrMaterialCount, setupResult.provisionedCount)
        assertEquals(tier.pbrMaterialCount, setupResult.materialIds.size)
        assertEquals(tier.pbrMaterialCount, uploadedNames.size)
        assertEquals(tier.pbrMaterialCount, committedObjects.size)
        // 50ms wait + 6 * (100ms upload + 25ms commit) = 800ms
        val expectedSetupNs = 50_000_000L + tier.pbrMaterialCount * 125_000_000L
        assertEquals(expectedSetupNs, setupResult.setupDurationNs)

        // Verify LiveLatencyRecorder keeps setup metric strictly separate from read-path timers.
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimWorkloadBenchmarkTest",
            testName = tier.id,
            budgets = LiveLatencyBudgets(),
            outputDir = File(System.getProperty("java.io.tmpdir"), "dense-pbr-setup-test"),
            monotonicMs = { fakeClockNs / 1_000_000L },
            monotonicNs = { fakeClockNs },
        )
        recorder.recordOperationNanos(
            name = DensePbrMaterialSetup.SETUP_OPERATION_NAME,
            elapsedNanos = setupResult.setupDurationNs,
            budgetMs = null,
            note = "pre-measurement setup",
        )

        val readPathNs = 42_000_000L // 42 ms pure read-path fetch
        recorder.recordOperationNanos("viewer_asset", readPathNs, recorder.budgets.viewerAssetMs)
        recorder.recordOperationNanos("asset_fetch", readPathNs, recorder.budgets.assetFetchMs)

        val report = recorder.buildReport()
        val setupOp = report.operations.single { it.name == DensePbrMaterialSetup.SETUP_OPERATION_NAME }
        val viewerAssetOp = report.operations.single { it.name == "viewer_asset" }
        val assetFetchOp = report.operations.single { it.name == "asset_fetch" }

        assertEquals(800.0, setupOp.elapsedMs, 0.01)
        assertEquals(42.0, viewerAssetOp.elapsedMs, 0.01)
        assertEquals(42.0, assetFetchOp.elapsedMs, 0.01)
        assertTrue("Setup operation without budget must stay withinBudget", setupOp.withinBudget)
    }
}
