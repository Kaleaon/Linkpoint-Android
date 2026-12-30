package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.LocalMeshBudgetExceededException
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.viewer.data.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ViewerHostLocalMeshDecodeCapsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(tier: DeviceTier): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("local_mesh_caps_${tier.name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val defaults = DeviceTierDefaults.forTier(tier)
        return ViewerHost(app, Prefs(sp, defaults)).also { createdHosts += it }
    }

    @Test
    fun registerLocalMeshEnforcesTierCapsAndFailsFastOnCumulativeDecodedBudgetAcrossTiers() {
        val sphereDae = PrimToColladaExporter.exportPrimParams(
            params = PrimParams(pathCurve = 0x20, profileCurve = 5),
            name = "HostSphere",
        ).daeBytes
        val parsed = MeshUploadEncoder.parseCollada(sphereDae, "sphere.dae")
        val encoded = MeshUploadEncoder.encodeMultiLodPackage(parsed)
        val decodedTotalBytes = MeshUploadEncoder.decodeAllLods(encoded.llMeshBytes)
            .values
            .sumOf { MeshFetcher.estimateDecodedMeshBytes(it) }

        for (tier in listOf(DeviceTier.CONSTRAINED, DeviceTier.STANDARD)) {
            val host = createHost(tier)
            assertEquals(tier, host.deviceTier)

            // Normal registration succeeds under active tier cap.
            val entry = host.localMeshController.registerLocalMesh(
                displayName = "Sphere-$tier",
                sourceBytes = sphereDae,
                sourceFileName = "sphere.dae",
            )
            assertNotNull(host.session.localMeshes.get(entry.id))

            // Tighten active registry budget so sourceBytes fits, but cumulative decoded LODs fail fast.
            val tightBudget = (decodedTotalBytes - 1L).coerceAtLeast(sphereDae.size.toLong() + 1L)
            assertTrue("Source DAE must fit under tightBudget", sphereDae.size.toLong() <= tightBudget)
            val _ = host.session.localMeshes.updateBudget(maxEntries = 4, maxTotalBytes = tightBudget)

            val ex = assertThrows(LocalMeshBudgetExceededException::class.java) {
                val _ = host.localMeshController.registerLocalMesh(
                    displayName = "Oversized-$tier",
                    sourceBytes = sphereDae,
                    sourceFileName = "sphere.dae",
                )
            }
            assertEquals(tightBudget, ex.maxBytes)
        }
    }
}
