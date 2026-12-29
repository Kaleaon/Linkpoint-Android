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
                listOf("teleport_rally_detail_sheet", "world_target_picker_sheet", "alt_monitor_sheet", "post_unpack_triage_sheet"),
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
}
