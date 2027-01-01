package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InventoryHygieneSheetDismissGuardRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val libraryRootId = UUID.fromString("00000000-0000-0000-0000-000000000002")
    private val objectsId = UUID.fromString("00000000-0000-0000-0000-000000000011")
    private val trashId = UUID.fromString("00000000-0000-0000-0000-000000000015")

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else UiComponentsR.string.inventory_hygiene_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private fun baseFolders(): LinkedHashMap<UUID, InventoryFolder> = linkedMapOf(
        rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
        libraryRootId to InventoryFolder(libraryRootId, null, "Library", typeDefault = 8, version = 1),
        objectsId to InventoryFolder(objectsId, rootId, "Objects", typeDefault = 6, version = 1),
        trashId to InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
    )

    @Test
    fun hygieneSheetBlocksDismissalWhileMutationBusyAndAllowsOnceIdle() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val folders = baseFolders()
            val state = InventoryState(
                rootId = rootId,
                libraryRootId = libraryRootId,
                folders = folders,
                items = emptyMap(),
                loaded = folders.keys.toSet(),
            )
            val softKeyHost = SoftKeyHost()
            var isMutationBusy by mutableStateOf(true)
            var dismissed = false

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                    CompositionLocalProvider(LocalSoftKeyRegistry provides softKeyHost) {
                        InventoryHygieneSheet(
                            host = host,
                            inv = state,
                            crawlProgress = InventoryCrawlProgress(isCrawling = false),
                            isConnected = true,
                            isMutationBusy = isMutationBusy,
                            onJumpToFolder = {},
                            onJumpToItem = {},
                            onTrashTargetsWithUndo = { _, _ -> },
                            onDismiss = { dismissed = true },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            assertNull(
                "Expected no Close right soft key while isMutationBusy is true",
                softKeyHost.activeEntry.value?.right,
            )
            val _ = composeRule.onNodeWithTag("inventory_hygiene_close_btn").performClick()
            composeRule.waitForIdle()
            assertFalse("Close button must not dismiss while isMutationBusy is true", dismissed)

            isMutationBusy = false
            composeRule.waitForIdle()

            assertNotNull(softKeyHost.activeEntry.value?.right)
            val _ = composeRule.onNodeWithTag("inventory_hygiene_close_btn").performClick()
            composeRule.waitForIdle()
            assertTrue("Close button must dismiss once isMutationBusy clears", dismissed)
        } finally {
            host.close()
        }
    }

    @Test
    fun hygieneSheetBlocksDismissalWhileExecutingBulkLinkDeletion() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val folders = baseFolders()
            val brokenLink = InventoryItem(
                id = UUID.randomUUID(),
                parentId = objectsId,
                name = "Broken Hat Link",
                assetType = InventoryLinkScanner.ASSET_LINK,
                invType = InventoryLinkScanner.ASSET_LINK,
                description = "",
                assetId = UUID.randomUUID(),
                ownerMask = InventoryItem.PERM_ALL,
            )
            val state = InventoryState(
                rootId = rootId,
                libraryRootId = libraryRootId,
                folders = folders,
                items = mapOf(objectsId to listOf(brokenLink)),
                loaded = folders.keys.toSet(),
            )
            val softKeyHost = SoftKeyHost()
            val deleteStarted = CompletableDeferred<Unit>()
            val releaseDelete = CompletableDeferred<LinkBulkOperationResult>()
            var dismissed = false

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                    CompositionLocalProvider(LocalSoftKeyRegistry provides softKeyHost) {
                        InventoryHygieneSheet(
                            host = host,
                            inv = state,
                            crawlProgress = InventoryCrawlProgress(isCrawling = false),
                            isConnected = true,
                            isMutationBusy = false,
                            onJumpToFolder = {},
                            onJumpToItem = {},
                            onTrashTargetsWithUndo = { _, _ -> },
                            onDismiss = { dismissed = true },
                            onDeleteLinksOverride = {
                                val _ = deleteStarted.complete(Unit)
                                releaseDelete.await()
                            },
                        )
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasTestTag("inventory_hygiene_tab_broken"))
                    .fetchSemanticsNodes().isNotEmpty()
            }

            val _ = composeRule.onNodeWithTag("inventory_hygiene_tab_broken").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasTestTag("inventory_hygiene_delete_broken_btn"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNode(isToggleable()).performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_hygiene_delete_broken_btn").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_hygiene_confirm_ok").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { deleteStarted.isCompleted }
            composeRule.waitForIdle()

            assertNull(
                "Expected no Close right soft key while bulk link deletion is executing",
                softKeyHost.activeEntry.value?.right,
            )
            val _ = composeRule.onNodeWithTag("inventory_hygiene_close_btn").performClick()
            composeRule.waitForIdle()
            assertFalse("Close button must not dismiss while isExecutingAction is true", dismissed)

            val _ = releaseDelete.complete(LinkBulkOperationResult(1, 1, 0, false, emptySet()))
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                softKeyHost.activeEntry.value?.right != null
            }
            val _ = composeRule.onNodeWithTag("inventory_hygiene_close_btn").performClick()
            composeRule.waitForIdle()
            assertTrue("Close button must dismiss after bulk link deletion completes", dismissed)
        } finally {
            host.close()
        }
    }
}
