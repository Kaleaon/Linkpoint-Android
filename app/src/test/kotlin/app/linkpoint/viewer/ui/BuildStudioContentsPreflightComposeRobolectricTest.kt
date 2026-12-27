package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BuildStudioContentsPreflightComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun recordingLiveBackend(
        delegate: BuildMutationBackend,
        recorded: MutableList<Pair<UUID, Long>>,
    ): BuildMutationBackend = object : BuildMutationBackend by delegate {
        override val isLiveSession: Boolean = true
        override val canMutate: Boolean = true
        override fun updateTaskInventoryItemPermissions(
            localId: Long,
            objectId: UUID,
            item: TaskInventoryItem,
            desiredNextOwnerMask: Long,
            onError: (String) -> Unit,
        ): Boolean {
            recorded += item.itemId to desiredNextOwnerMask
            return true
        }
    }

    @Test
    fun displaysPerRowBadgesLeakBannerPackagingWarningsAndFixesEligibleItems() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 201L, fullId = objId)
        val defaultNameBox = ObjectInspectInfo(
            objectId = objId,
            name = "Object",
            ownerId = null,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val leakScript = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "FullPermScript.lsl",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            nextOwnerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
        )
        val readOnlyItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "ThirdPartyPart",
            description = "",
            assetType = 6,
            invType = 6,
            ownerMask = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_TRANSFER,
            nextOwnerMask = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_TRANSFER,
        )
        val items = listOf(leakScript, readOnlyItem)
        val recorded = mutableListOf<Pair<UUID, Long>>()
        val backend = recordingLiveBackend(
            delegate = LiveSessionBuildBackend(app.host.session, disconnectedMessage = "Disconnected"),
            recorded = recorded,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = defaultNameBox,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = app.host,
                    )
                }
            }
        }

        // Preflight strip, leak banner, and packaging warnings (default name, missing landmark & notecard)
        val _ = composeRule.onNodeWithTag("contents_preflight_strip").assertExists()
        val _ = composeRule.onNodeWithTag("contents_preflight_leak_banner").assertExists()
        val _ = composeRule.onNodeWithTag("contents_preflight_warning_default_name").assertExists()
        val _ = composeRule.onNodeWithTag("contents_preflight_warning_missing_landmark").assertExists()
        val _ = composeRule.onNodeWithTag("contents_preflight_warning_missing_notecard").assertExists()
        composeRule.onNodeWithTag("contents_preflight_warning_missing_script").assertDoesNotExist()

        // Per-item badges and fix gating
        val _ = composeRule.onNodeWithTag("contents_item_perms_${leakScript.itemId}").assertExists()
        val _ = composeRule.onNodeWithTag("contents_item_perms_${readOnlyItem.itemId}").assertExists()
        val _ = composeRule.onNodeWithTag("contents_item_readonly_${readOnlyItem.itemId}").assertExists()
        val _ = composeRule.onNodeWithTag("contents_item_fix_${leakScript.itemId}").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("contents_item_fix_${readOnlyItem.itemId}").assertIsNotEnabled()

        // Selecting Full Perm clears the leak banner
        val _ = composeRule.onNodeWithTag("contents_preflight_preset_full_perm").performScrollTo().performClick()
        composeRule.onNodeWithTag("contents_preflight_leak_banner").assertDoesNotExist()

        // Switching to Mod / Copy / No-Transfer restores leak banner and allows one-tap fix
        val _ = composeRule.onNodeWithTag("contents_preflight_preset_mod_copy_no_transfer").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("contents_preflight_leak_banner").assertExists()
        val _ = composeRule.onNodeWithTag("contents_item_fix_${leakScript.itemId}").performScrollTo().performClick()
        assertEquals(1, recorded.size)
        assertEquals(leakScript.itemId, recorded.single().first)
        assertEquals(
            ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
            recorded.single().second and ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
        )

        // Batch "Fix all eligible" requires confirmation dialog
        recorded.clear()
        val _ = composeRule.onNodeWithTag("contents_preflight_fix_all").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("contents_preflight_fix_all_confirm").performClick()
        assertEquals(1, recorded.size)
        assertEquals(leakScript.itemId, recorded.single().first)

        // Collapsing preflight hides preset chips
        val _ = composeRule.onNodeWithTag("contents_preflight_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("contents_preflight_preset_full_perm").assertDoesNotExist()
    }

    @Test
    fun fixControlsDisabledWhenOfflineOrDisconnected() {
        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 202L, fullId = objId)
        val boxInfo = ObjectInspectInfo(
            objectId = objId,
            name = "Outfit Box",
            ownerId = null,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val leakItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "Dress",
            description = "",
            assetType = 5,
            invType = 5,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            nextOwnerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
        )
        val items = listOf(leakItem)
        val offlineBackend = OfflineSceneBuildBackend(OfflineBuildStudioState())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = offlineBackend,
                        selectedObject = selected,
                        inspectInfo = boxInfo,
                        items = items,
                        loadState = TaskInventoryLoadState.Loaded(items),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = null,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("contents_item_fix_${leakItem.itemId}").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("contents_preflight_fix_all").assertIsNotEnabled()
    }

    @Test
    fun contentsTabRendersLocalizedOfflineNoticeUnderGermanLocale() {
        RuntimeEnvironment.setQualifiers("+de")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedGerman = app.getString(R.string.world_build_studio_offline_script_execution_unsupported)
        assertNotEquals(OfflineSceneBuildBackend.OFFLINE_SCRIPT_EXECUTION_UNSUPPORTED_MESSAGE, expectedGerman)

        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 203L, fullId = objId)
        val offlineBackend = OfflineSceneBuildBackend(OfflineBuildStudioState())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioContentsTab(
                        backend = offlineBackend,
                        selectedObject = selected,
                        inspectInfo = null,
                        items = emptyList(),
                        loadState = TaskInventoryLoadState.Loaded(emptyList()),
                        scriptStatusMap = emptyMap(),
                        isConnected = true,
                        host = null,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("contents_offline_notice").assertTextEquals(expectedGerman)
    }
}
