package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogOverlaySnapshotSpecTest {
    @Test
    fun everyRepresentativeOverlayResolvesAndRequiresAllGoldenBucketsExactlyOnce() {
        val spec = CatalogOverlayVisualSnapshotSpec
        val ids = spec.ALL_SNAPSHOT_SURFACE_IDS
        val representative = spec.REPRESENTATIVE_STRESS_SURFACE_IDS
        val registered = (
            OverlayRegistry.SNAPSHOT_ENTRIES.map { it.surfaceId } +
                OverlayRegistry.CONCRETE_ENTRIES.map { it.surfaceId }
            ).toSet()
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(representative.size, representative.toSet().size)
        assertTrue(registered.containsAll(ids))
        assertTrue(ids.containsAll(representative))
        assertTrue(
            spec.CONCRETE_SNAPSHOT_SURFACE_IDS.containsAll(
                listOf("teleport_rally_detail_sheet", "world_target_picker_sheet", "alt_monitor_sheet"),
            ),
        )
        assertTrue(
            spec.PRIMARY_SNAPSHOT_SURFACE_IDS.containsAll(
                OverlayRegistry.CATALOG_ENTRIES.map { it.surfaceId } +
                    OverlayRegistry.COMMERCE_CONFIRMATION_SHELL_ENTRY.surfaceId,
            ),
        )
        val expected = spec.ALL_EXPECTED_SNAPSHOTS
        assertEquals(expected.size, expected.toSet().size)
        for (id in representative) {
            for (bucket in spec.REQUIRED_FORM_FACTOR_BUCKETS + spec.STRESS_BUCKETS) {
                assertTrue(
                    "Missing required snapshot for $id / $bucket",
                    spec.snapshotFileName(id, bucket) in expected,
                )
            }
        }
    }

    @Test
    fun primaryTierPolicyPromotesHighRiskArchetypesAndNonProductionShellsAndCoreUsesNineBuckets() {
        val spec = CatalogOverlayVisualSnapshotSpec
        val primaryIds = spec.PRIMARY_SNAPSHOT_SURFACE_IDS.toSet()
        for (entry in OverlayRegistry.CONCRETE_ENTRIES) {
            if (spec.isPrimaryTierOverlay(entry)) {
                assertTrue(
                    "Expected policy-promoted overlay '${entry.surfaceId}' " +
                        "(archetype=${entry.archetype}, shellPolicy=${entry.shellPolicy}) in PRIMARY_SNAPSHOT_SURFACE_IDS",
                    entry.surfaceId in primaryIds,
                )
            }
        }
        assertEquals(
            listOf(
                spec.BUCKET_PHONE_360DP,
                spec.BUCKET_PHONE_360DP_LIGHT,
                spec.BUCKET_PHONE_360DP_IME_OPEN,
                spec.BUCKET_TABLET_768DP,
                spec.BUCKET_RTL_360DP,
                spec.BUCKET_FONT_SCALE_1_5X,
                spec.BUCKET_PHONE_320DP,
                spec.BUCKET_FONT_SCALE_2_0X,
                spec.BUCKET_LANDSCAPE_640X360DP,
            ),
            spec.CORE_CONCRETE_OVERLAY_BUCKETS,
        )
    }
}
