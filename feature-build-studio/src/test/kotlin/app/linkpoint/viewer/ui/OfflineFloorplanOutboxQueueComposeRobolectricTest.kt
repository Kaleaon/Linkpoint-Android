package app.linkpoint.viewer.ui

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
class OfflineFloorplanOutboxQueueComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createTestOutboxStore(): OfflineOutboxStore {
        val key = SecretKeySpec(ByteArray(32) { 0x42.toByte() }, "AES")
        return OfflineOutboxStore(
            rootDir = Files.createTempDirectory("floorplan_outbox_test").toFile(),
            keyProvider = { key },
        )
    }

    @Test
    fun offlineBuildStudioQueuesFloorplanWithoutMutatingActiveScene() {
        val accountScope = "agni:alice_resident"
        val outboxStore = createTestOutboxStore()
        val textureStore = LocalTextureRegistry()
        val state = OfflineBuildStudioState()
        val existingPrim = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val initialPrims = state.primsSnapshot()
        val initialSelection = state.selectedLocalIds
        val initialCanUndo = state.canUndo
        val initialHistoryEntryId = state.sceneHistory.current?.id
        lateinit var capturedScreenState: OfflineBuildStudioScreenState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                val screenState = rememberOfflineBuildStudioScreenState(
                    state = state,
                    accountScope = accountScope,
                    gridKey = GridCacheKey.DEFAULT,
                )
                capturedScreenState = screenState
                val scope = rememberCoroutineScope()
                OfflineBuildStudioFloorplanOutboxDialogs(
                    screenState = screenState,
                    controller = null,
                    state = state,
                    host = null,
                    prims = state.primsSnapshot(),
                    tierDefaults = DeviceTierDefaults.STANDARD,
                    outboxTierDefaults = DeviceTierDefaults.STANDARD,
                    outboxStore = outboxStore,
                    normalizedAccountScope = accountScope,
                    effectiveTextureStore = textureStore,
                    resolvedOfflineBaseMaterialLookup = { null },
                    currentFallbackPbrMaterialsProvider = { emptyMap() },
                    currentFallbackBundledAssetsProvider = { emptyMap() },
                    outboxStagingFreeSpaceBytesProvider = { 512L * 1024L * 1024L },
                    scope = scope,
                )
            }
        }

        val initialCameraState = capturedScreenState.cameraState

        // Open Floorplan Editor, add 8x6m room (5 prims), and tap Queue for Sync.
        composeRule.runOnIdle {
            capturedScreenState.showFloorplanEditor = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_preset_room").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_queue_outbox").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Active scene, selection, undo stack, and camera state must remain completely unchanged.
        assertEquals(initialPrims.map { it.localId }, state.primsSnapshot().map { it.localId })
        assertEquals(listOf(existingPrim.localId), state.primsSnapshot().map { it.localId })
        assertEquals(initialSelection, state.selectedLocalIds)
        assertEquals(initialCanUndo, state.canUndo)
        assertEquals(initialHistoryEntryId, state.sceneHistory.current?.id)
        assertEquals(initialCameraState, capturedScreenState.cameraState)

        // Outbox dialog shows the floorplan's name and exact prim count (5 prims, not 6).
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_prim_count")
            .assertTextContains("5", substring = true)
        val nameInput = composeRule.onNodeWithTag("offline_studio_outbox_project_name_input")
        val _ = nameInput.assertTextContains("Floorplan", substring = true)
        nameInput.performTextClearance()
        nameInput.performTextInput("Custom Loft Plan")

        val _ = composeRule.onNodeWithTag("offline_studio_outbox_confirm_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            outboxStore.loadItems(accountScope).size == 1
        }

        // Scene and camera are still untouched, and pendingOutboxProject is cleared.
        assertEquals(listOf(existingPrim.localId), state.primsSnapshot().map { it.localId })
        assertEquals(initialSelection, state.selectedLocalIds)
        assertEquals(initialHistoryEntryId, state.sceneHistory.current?.id)
        assertEquals(initialCameraState, capturedScreenState.cameraState)
        assertNull(capturedScreenState.pendingOutboxProject)

        // Staged .pfs contains only the 5 floorplan prims with the edited project name.
        val payload = outboxStore.loadItems(accountScope).single().payload
            as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals("Custom Loft Plan", payload.projectName)
        val parsed = File(payload.pfsFilePath).inputStream().use { PrimforgeProjectCodec.read(it) }
        assertEquals("Custom Loft Plan", parsed.project.manifest.projectName)
        assertEquals(5, parsed.project.prims.size)
    }

    @Test
    fun offlineBuildStudioDismissingFloorplanOutboxDialogClearsPendingProjectForSceneQueue() {
        val accountScope = "agni:alice_resident"
        val outboxStore = createTestOutboxStore()
        val textureStore = LocalTextureRegistry()
        val state = OfflineBuildStudioState()
        val existingPrim = state.createPrim(preset = OfflinePrimShapePreset.SPHERE)
        lateinit var capturedScreenState: OfflineBuildStudioScreenState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                val screenState = rememberOfflineBuildStudioScreenState(
                    state = state,
                    accountScope = accountScope,
                    gridKey = GridCacheKey.DEFAULT,
                )
                capturedScreenState = screenState
                val scope = rememberCoroutineScope()
                OfflineBuildStudioFloorplanOutboxDialogs(
                    screenState = screenState,
                    controller = null,
                    state = state,
                    host = null,
                    prims = state.primsSnapshot(),
                    tierDefaults = DeviceTierDefaults.STANDARD,
                    outboxTierDefaults = DeviceTierDefaults.STANDARD,
                    outboxStore = outboxStore,
                    normalizedAccountScope = accountScope,
                    effectiveTextureStore = textureStore,
                    resolvedOfflineBaseMaterialLookup = { null },
                    currentFallbackPbrMaterialsProvider = { emptyMap() },
                    currentFallbackBundledAssetsProvider = { emptyMap() },
                    outboxStagingFreeSpaceBytesProvider = { 512L * 1024L * 1024L },
                    scope = scope,
                )
            }
        }

        // Trigger floorplan Queue for Sync, then dismiss the outbox dialog.
        composeRule.runOnIdle {
            capturedScreenState.showFloorplanEditor = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_preset_room").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_queue_outbox").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_studio_outbox_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_prim_count")
            .assertTextContains("5", substring = true)
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_cancel_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("offline_studio_outbox_dialog").assertDoesNotExist()
        assertNull(capturedScreenState.pendingOutboxProject)
        assertEquals(listOf(existingPrim.localId), state.primsSnapshot().map { it.localId })
        assertTrue(outboxStore.loadItems(accountScope).isEmpty())

        // Subsequent normal scene-level Queue Outbox must reflect the 1-prim active scene, not the dismissed floorplan.
        composeRule.runOnIdle {
            capturedScreenState.showOutboxQueueDialog = true
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_studio_outbox_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_prim_count")
            .assertTextContains("1", substring = true)
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_confirm_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            outboxStore.loadItems(accountScope).size == 1
        }

        val payload = outboxStore.loadItems(accountScope).single().payload
            as OfflineOutboxPayload.DeferredStudioBuildSync
        val parsed = File(payload.pfsFilePath).inputStream().use { PrimforgeProjectCodec.read(it) }
        assertEquals(1, parsed.project.prims.size)
    }
}
