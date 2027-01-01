package app.linkpoint.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfettoTraceCatalogTest {
    @Test
    fun resolvesAllExactAndParameterizedSections() {
        val expectedExact = mapOf(
            "Linkpoint.Frame" to "rendererFrameDurationMs",
            "Linkpoint.Render" to "rendererRenderDurationMs",
            "Linkpoint.GpuSubmitSwap" to "rendererGpuSubmitSwapDurationMs",
            "Linkpoint.SceneSync" to "rendererSceneSyncDurationMs",
            "Linkpoint.AvatarSkin" to "rendererAvatarSkinDurationMs",
            "Linkpoint.GpuTextureUpload" to "rendererGpuTextureUploadDurationMs",
            "Linkpoint.TextureDecode" to "rendererTextureDecodeDurationMs",
            "Linkpoint.MeshDecode" to "rendererMeshDecodeDurationMs",
            "Linkpoint.HudRender" to "rendererHudRenderDurationMs",
            "Linkpoint.HudSync" to "rendererHudSyncDurationMs",
            "Linkpoint.ProjectedLabels" to "rendererProjectedLabelsDurationMs",
            "Linkpoint.SculptDecode" to "rendererSculptDecodeDurationMs",
            "Linkpoint.GpuMediaUpload" to "rendererGpuMediaUploadDurationMs",
            "Linkpoint.EventQueuePoll" to "rendererEventQueuePollDurationMs",
            "Linkpoint.First3DFrame" to "rendererFirst3DFrameDurationMs",
            "Linkpoint.RegionFirst3DFrame" to "rendererRegionFirst3DFrameDurationMs",
            "Linkpoint.SceneRezWindowStart" to "rendererSceneRezWindowStartDurationMs",
            "Linkpoint.SceneRezConverged" to "rendererSceneRezConvergedDurationMs",
        )
        for ((sliceName, expectedMetric) in expectedExact) {
            assertEquals(expectedMetric, PerfettoTraceCatalog.resolveMetricName(sliceName))
        }

        assertEquals(
            "rendererAssetDecodeMaterialDurationMs",
            PerfettoTraceCatalog.resolveMetricName("Linkpoint.AssetDecode.Material"),
        )
        assertEquals(
            "rendererAssetDecodeSculptMapDurationMs",
            PerfettoTraceCatalog.resolveMetricName("Linkpoint.AssetDecode.Sculpt map"),
        )
        assertEquals(
            "rendererAssetDecodeAnimationDurationMs",
            PerfettoTraceCatalog.resolveMetricName("Linkpoint.AssetDecode.Animation"),
        )
        assertEquals(
            "rendererAssetDecodeSettingsDurationMs",
            PerfettoTraceCatalog.resolveMetricName("Linkpoint.AssetDecode.Settings"),
        )
    }

    @Test
    fun excludesStructuralWrapperAndUnknownSlices() {
        assertNull(PerfettoTraceCatalog.resolveMetricName("Linkpoint.Swap"))
        assertNull(PerfettoTraceCatalog.resolveMetricName("Linkpoint.UnknownSection"))
        assertNull(PerfettoTraceCatalog.resolveMetricName("Linkpoint.AssetDecode.   "))
        assertTrue(PerfettoTraceCatalog.wrapperExclusions.any { it.sliceName == "Linkpoint.Swap" })
    }

    @Test
    fun normalizesAssetDecodeLabelsWithoutSpacesOrPunctuation() {
        assertEquals("SculptMap", PerfettoTraceCatalog.normalizeMetricToken("Sculpt map"))
        assertEquals("PbrMaterialV2", PerfettoTraceCatalog.normalizeMetricToken("pbr-material_v2"))
        assertEquals("", PerfettoTraceCatalog.normalizeMetricToken("  ---  "))
        for (metricName in PerfettoTraceCatalog.allExportedMetricNames()) {
            assertTrue(
                "Metric name '$metricName' must contain only alphanumeric characters",
                metricName.all { it.isLetterOrDigit() },
            )
        }
    }

    @Test
    fun buildsPerfettoSqlPredicatesForExactAndPrefixSections() {
        val predicates = PerfettoTraceCatalog.buildPerfettoSlicePredicates()
        assertTrue(predicates.contains("""( slice.name = "Linkpoint.Frame" )"""))
        assertTrue(predicates.contains("""( slice.name = "Linkpoint.HudRender" )"""))
        assertTrue(predicates.contains("""( slice.name = "Linkpoint.EventQueuePoll" )"""))
        assertTrue(predicates.contains("""( slice.name LIKE "Linkpoint.AssetDecode.%" )"""))
        assertTrue(predicates.none { "Linkpoint.Swap" in it })
    }

    @Test
    fun classifiesAllNewlyTrackedMetricsAsOptionalSubsystems() {
        val newlyTracked = setOf(
            "rendererHudRenderDurationMs",
            "rendererHudSyncDurationMs",
            "rendererProjectedLabelsDurationMs",
            "rendererSculptDecodeDurationMs",
            "rendererGpuMediaUploadDurationMs",
            "rendererEventQueuePollDurationMs",
        )
        for (entry in PerfettoTraceCatalog.exactSections) {
            if (entry.metricName in newlyTracked) {
                assertEquals(PerfettoTraceTier.SUBSYSTEM, entry.tier)
                assertEquals(false, entry.requiredInBaseline)
            }
        }
        for (prefix in PerfettoTraceCatalog.prefixSections) {
            assertEquals(PerfettoTraceTier.SUBSYSTEM, prefix.tier)
        }
    }
}
