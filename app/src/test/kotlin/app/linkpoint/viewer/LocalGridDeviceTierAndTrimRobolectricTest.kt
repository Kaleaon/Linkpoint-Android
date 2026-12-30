package app.linkpoint.viewer

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.OarExportResult
import app.linkpoint.core.sim.OarImportResult
import app.linkpoint.core.sim.OarLimitExceededException
import app.linkpoint.core.sim.OarLimitType
import app.linkpoint.core.sim.OarReadLimits
import app.linkpoint.viewer.ui.formatOarExportNotice
import app.linkpoint.viewer.ui.formatOarImportError
import app.linkpoint.viewer.ui.formatOarImportNotice
import app.linkpoint.viewer.ui.importOarFromStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class LocalGridDeviceTierAndTrimRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun linkpointAppForwardsTrimMemoryAndOnLowMemoryToLocalGridRuntime() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tempDir = Files.createTempDirectory("app-local-grid-trim").toFile()
        var stopSelfCalls = 0
        val service = object : LocalGridService() {
            override fun setLocalGridEnabledPref(enabled: Boolean) = Unit
            override fun stopForegroundNotification() = Unit
            override fun requestStopSelf() {
                stopSelfCalls++
            }
            override fun unregisterNsdAdvertisement() = Unit
        }
        val server = LocalGridServer(
            storageFile = File(tempDir, "residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        ).start()
        try {
            service.server = server
            LocalGridService.activeInstance = service
            LocalGridRuntime.update(
                LocalGridStatus.Hosting(server.endpoint.loginUrl, shareable = false, inviteCode = null),
                secret = "secret",
                server = server,
            )

            // MODERATE (5) and NORMAL (10) forward trim without stopping idle server.
            app.onTrimMemory(5)
            assertTrue(LocalGridRuntime.status.value is LocalGridStatus.Hosting)
            assertEquals(0, stopSelfCalls)

            app.onTrimMemory(10)
            assertTrue(LocalGridRuntime.status.value is LocalGridStatus.Hosting)
            assertEquals(0, stopSelfCalls)

            // onLowMemory forwards AGGRESSIVE trim and stops idle zero-peer server cleanly.
            app.onLowMemory()
            assertEquals(LocalGridStatus.Stopped, LocalGridRuntime.status.value)
            assertNull(service.server)
            assertEquals(1, stopSelfCalls)
        } finally {
            LocalGridService.activeInstance = null
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            val _ = runCatching { server.close() }
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun destinationScreensImportOarFromStreamResolvesDeviceTierLimitsAndFormatsLimitErrors() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var capturedLimits: OarReadLimits? = null
        val result = importOarFromStream(
            context = app,
            input = ByteArrayInputStream(ByteArray(0)),
            importer = { _, limits ->
                capturedLimits = limits
                OarImportResult(prims = emptyList(), assetEntryCount = 0, regionName = "Test")
            },
        )
        assertEquals("Test", result.regionName)
        assertEquals(
            "DestinationScreens must pass resolved DeviceTierDefaults.oarReadLimits",
            app.deviceTierDefaults.oarReadLimits,
            capturedLimits,
        )

        val entriesMsg = formatOarImportError(
            app,
            OarLimitExceededException(OarLimitType.MAX_ENTRIES, 2048L, "raw entries"),
        )
        assertTrue("Expected entry limit message, got: $entriesMsg", entriesMsg.contains("entry limit"))

        val entrySizeMsg = formatOarImportError(
            app,
            OarLimitExceededException(OarLimitType.MAX_ENTRY_BYTES, 4L * 1024L * 1024L, "raw entry bytes"),
        )
        assertTrue("Expected file size limit message, got: $entrySizeMsg", entrySizeMsg.contains("file size limit"))

        val totalSizeMsg = formatOarImportError(
            app,
            OarLimitExceededException(OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES, 16L * 1024L * 1024L, "raw total bytes"),
        )
        assertTrue("Expected decompressed size limit message, got: $totalSizeMsg", totalSizeMsg.contains("decompressed size limit"))

        val primsMsg = formatOarImportError(
            app,
            OarLimitExceededException(OarLimitType.MAX_PRIMS, 1024L, "raw prims"),
        )
        assertTrue("Expected prim limit message, got: $primsMsg", primsMsg.contains("prim limit"))
    }

    @Test
    fun destinationScreensFormatOarImportNoticeReportsLoadedAndSkippedAssetCountsAccurately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val twoPrims = listOf(
            LocalScenePrim(1L, "Arch", 128f, 128f, 25f, 1f, 1f, 1f),
            LocalScenePrim(2L, "Pillar", 130f, 128f, 25f, 1f, 1f, 3f),
        )

        val allLoaded = formatOarImportNotice(
            app,
            OarImportResult(
                prims = twoPrims,
                assetEntryCount = 4,
                regionName = "Builder Island",
                loadedAssetCount = 4,
                skippedAssetCount = 0,
            ),
        )
        assertEquals("Imported 2 prims (4 assets loaded) from Builder Island.", allLoaded)

        val partialWithSkipped = formatOarImportNotice(
            app,
            OarImportResult(
                prims = twoPrims.take(1),
                assetEntryCount = 5,
                regionName = null,
                loadedAssetCount = 2,
                skippedAssetCount = 3,
            ),
        )
        assertEquals(
            "Imported 1 prim (2 assets loaded, 3 skipped) from ${LocalGridServer.REGION_NAME}.",
            partialWithSkipped,
        )
    }

    @Test
    fun destinationScreensFormatOarExportNoticeSurfacesNormalizationWarnings() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        val clean = formatOarExportNotice(
            app,
            OarExportResult(primCount = 3, bytesWritten = 2048L),
        )
        assertTrue("Clean export should report prim count, got: $clean", clean.startsWith("Exported 3 prims ("))
        assertTrue("Clean export should not mention normalization, got: $clean", !clean.contains("Linksets normalized"))

        val flattenedOnly = formatOarExportNotice(
            app,
            OarExportResult(primCount = 3, bytesWritten = 2048L, flattenedPrimCount = 1),
        )
        assertTrue(
            "Expected flattened warning, got: $flattenedOnly",
            flattenedOnly.endsWith("Linksets normalized: 1 nested prim flattened."),
        )

        val cycleAndFlattened = formatOarExportNotice(
            app,
            OarExportResult(primCount = 5, bytesWritten = 4096L, flattenedPrimCount = 2, brokenCycleCount = 1),
        )
        assertTrue(
            "Expected both warnings, got: $cycleAndFlattened",
            cycleAndFlattened.endsWith("Linksets normalized: 2 nested prims flattened, 1 parent cycle broken."),
        )
    }
}
