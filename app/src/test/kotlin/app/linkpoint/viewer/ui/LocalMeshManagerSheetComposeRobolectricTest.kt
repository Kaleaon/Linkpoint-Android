package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.LocalMeshEntry
import app.linkpoint.core.scene.LocalMeshObjectBinding
import app.linkpoint.core.scene.LocalMeshObjectRestore
import app.linkpoint.core.scene.LocalMeshRegistry
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LocalMeshManagerSheetComposeRobolectricTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun syntheticId(seq: Long): UUID = UUID(
        0x4c504c4d_4c4d4000L or (seq and 0x0FFFL),
        0x8000000000000000UL.toLong() or seq,
    )

    private fun sampleEntry(
        seq: Long,
        name: String,
        rigged: Boolean,
        joints: Int,
        tris: Int,
    ): LocalMeshEntry = LocalMeshEntry(
        id = syntheticId(seq),
        displayName = name,
        sourceFileName = "$name.dae",
        sourceBytes = byteArrayOf(1, 2, 3),
        decodedLods = emptyMap(),
        lodTriangleCounts = mapOf(
            MeshLodTier.HIGH to tris,
            MeshLodTier.MEDIUM to tris / 2,
            MeshLodTier.LOW to tris / 4,
            MeshLodTier.LOWEST to tris / 8,
        ),
        isRigged = rigged,
        jointCount = joints,
        createdAtMs = 1L,
    )

    @Test
    fun rendersTabsCardsLodChipsActionsUndoAndEnforces48dpTargets() {
        val riggedEntry = sampleEntry(1L, "CyberJacket_v4", rigged = true, joints = 26, tris = 14220)
        val staticEntry = sampleEntry(2L, "NeonSign_LOD0", rigged = false, joints = 0, tris = 3840)

        var appliedTarget: Pair<Long, UUID>? = null
        var reloadedId: UUID? = null
        var pickedLod: Pair<UUID, MeshLodTier>? = null
        var promotedId: UUID? = null
        var rezzedId: UUID? = null
        var clearedTarget: Long? = null
        var removedId: UUID? = null
        var undoneId: UUID? = null
        var dismissed = false

        val prim = LocalMeshTargetOption(localId = 101L, displayName = "Test Prim")
        val attachment = LocalMeshTargetOption(localId = 202L, displayName = "Jacket Attachment", subtitle = "Chest")
        val bindings = mapOf(
            101L to LocalMeshObjectBinding(
                localId = 101L,
                localMeshId = riggedEntry.id,
                originalSculpt = null,
                originalScale = Vec3(1f, 1f, 1f),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalMeshManagerSheet(
                    entries = listOf(riggedEntry, staticEntry),
                    bindings = bindings,
                    selectedPrim = prim,
                    wornAttachments = listOf(attachment),
                    onAddMesh = { _, _, _, _, _ -> riggedEntry },
                    onReloadMesh = { _, _, _, _, _ -> riggedEntry },
                    onAssignLod = { _, _, _, _, _ -> riggedEntry },
                    onApplyMesh = { localId, meshId ->
                        appliedTarget = localId to meshId
                        true
                    },
                    onClearTargetOverride = { localId ->
                        clearedTarget = localId
                        true
                    },
                    onRezPlaceholder = { meshId ->
                        rezzedId = meshId
                        LocalMeshRegistry.PLACEHOLDER_LOCAL_ID_BASE + 1L
                    },
                    onRemoveMesh = { meshId ->
                        removedId = meshId
                        emptyList<LocalMeshObjectRestore>()
                    },
                    onUndoRemoveMesh = { entry, _ ->
                        undoneId = entry.id
                    },
                    onPromoteToUpload = { meshId -> promotedId = meshId },
                    onDismiss = { dismissed = true },
                    onRequestLodPickOverride = { meshId, tier -> pickedLod = meshId to tier },
                    onRequestReloadPickOverride = { entry -> reloadedId = entry.id },
                )
            }
        }

        // Title & target bar
        composeRule.onNodeWithTag("local_mesh_title").assertIsDisplayed()
        composeRule.onNodeWithTag("local_mesh_tab_selected_prim").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("local_mesh_tab_worn_attachment").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("local_mesh_add_button").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("local_mesh_auto_reload_switch").assertHeightIsAtLeast(48.dp)

        // Target caption shows Selected Prim initially, switches to Worn Attachment on tab click
        composeRule.onNodeWithTag("local_mesh_target_caption").assertTextContains("Test Prim", substring = true)
        composeRule.onNodeWithTag("local_mesh_tab_worn_attachment").performClick()
        composeRule.onNodeWithTag("local_mesh_target_caption").assertTextContains("Jacket Attachment", substring = true)

        // Apply rigged mesh to worn attachment
        composeRule.onNodeWithTag("local_mesh_apply_${riggedEntry.id}").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(202L to riggedEntry.id, appliedTarget)

        // Tap Medium LOD chip
        composeRule.onNodeWithTag("local_mesh_lod_${riggedEntry.id}_medium").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(riggedEntry.id to MeshLodTier.MEDIUM, pickedLod)

        // Tap Reload and Upload
        composeRule.onNodeWithTag("local_mesh_reload_${riggedEntry.id}").performClick()
        assertEquals(riggedEntry.id, reloadedId)
        composeRule.onNodeWithTag("local_mesh_upload_${riggedEntry.id}").performClick()
        assertEquals(riggedEntry.id, promotedId)

        // Tap Remove and Undo banner
        composeRule.onNodeWithTag("local_mesh_remove_${riggedEntry.id}").performClick()
        assertEquals(riggedEntry.id, removedId)
        composeRule.onNodeWithTag("local_mesh_undo_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("local_mesh_undo_button").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        assertEquals(riggedEntry.id, undoneId)

        // Switch back to Selected Prim and verify Clear + Rez Placeholder + Close
        composeRule.onNodeWithTag("local_mesh_tab_selected_prim").performClick()
        composeRule.onNodeWithTag("local_mesh_clear_button").assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(101L, clearedTarget)

        composeRule.onNodeWithTag("local_mesh_rez_placeholder_button").assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(riggedEntry.id, rezzedId)

        composeRule.onNodeWithText("CyberJacket_v4").assertIsDisplayed()
        composeRule.onNodeWithTag("local_mesh_close_button").assertHeightIsAtLeast(48.dp).performClick()
        assertTrue(dismissed)
    }
}
