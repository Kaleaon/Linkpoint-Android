package app.linkpoint.viewer.ui

import android.content.ComponentCallbacks2
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.HypergridAuditFinding
import app.linkpoint.core.model.HypergridAuditIssue
import app.linkpoint.core.model.HypergridOutfitAuditResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.sim.IarArchiveFolder
import app.linkpoint.core.sim.IarArchiveItem
import app.linkpoint.core.sim.IarImportSummary
import app.linkpoint.core.sim.IarInspectResult
import app.linkpoint.core.sim.IarReadLimits
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.LocalGridServerNotRunningException
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HypergridSuitcaseAndIarUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun folderRowShowsSuitcaseBadgeOnOpenSimAndHidesOnSecondLife() {
        val rootId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val suitcase = InventoryFolder(
            id = suitcaseId,
            parentId = rootId,
            name = "My Suitcase",
            typeDefault = ViewerSession.FT_SUITCASE,
            version = 1,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                suitcaseId to suitcase,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                FolderRow(
                    folder = suitcase,
                    inv = inv,
                    showLocation = false,
                    isOpenSimGrid = true,
                    onOpen = {},
                    onOpenActions = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag(
            "inventory_suitcase_badge_$suitcaseId",
            useUnmergedTree = true,
        ).assertExists()
    }

    @Test
    fun folderRowHidesSuitcaseBadgeOnSecondLifeGrid() {
        val rootId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val suitcase = InventoryFolder(
            id = suitcaseId,
            parentId = rootId,
            name = "My Suitcase",
            typeDefault = ViewerSession.FT_SUITCASE,
            version = 1,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                suitcaseId to suitcase,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                FolderRow(
                    folder = suitcase,
                    inv = inv,
                    showLocation = false,
                    isOpenSimGrid = false,
                    onOpen = {},
                    onOpenActions = {},
                )
            }
        }

        composeRule.onNodeWithTag(
            "inventory_suitcase_badge_$suitcaseId",
            useUnmergedTree = true,
        ).assertDoesNotExist()
    }

    @Test
    fun hypergridHopWarningCardDisplaysFlaggedItemsAndInvokesCopyEligible() {
        val suitcaseId = UUID.randomUUID()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Exportable Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_EXPORT,
        )
        val audit = HypergridOutfitAuditResult(
            targetGridHost = "hg.osgrid.org:80",
            suitcaseFolderId = suitcaseId,
            auditedItemCount = 1,
            findings = listOf(
                HypergridAuditFinding(
                    cofEntry = item,
                    resolvedItem = item,
                    issues = setOf(HypergridAuditIssue.OUTSIDE_SUITCASE),
                    canCopyToSuitcase = true,
                ),
            ),
        )
        var copyClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HypergridHopWarningCard(
                    audit = audit,
                    copyingToSuitcase = false,
                    suitcaseCopyNotice = null,
                    onCopyEligibleToSuitcase = { copyClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("hypergrid_hop_warning_card").assertExists()
        val _ = composeRule.onNodeWithText("Exportable Boots").assertExists()
        val _ = composeRule.onNodeWithTag("hypergrid_copy_to_suitcase_button").performClick()
        assertEquals(1, copyClicks)
    }

    @Test
    fun hypergridHopWarningCardShowsUnresolvedLinkStatusWithoutCopyButton() {
        val suitcaseId = UUID.randomUUID()
        val unresolvedLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Unloaded Travel Coat",
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val audit = HypergridOutfitAuditResult(
            targetGridHost = "hg.osgrid.org:80",
            suitcaseFolderId = suitcaseId,
            auditedItemCount = 1,
            findings = listOf(
                HypergridAuditFinding(
                    cofEntry = unresolvedLink,
                    resolvedItem = unresolvedLink,
                    issues = setOf(HypergridAuditIssue.UNRESOLVED_LINK),
                    canCopyToSuitcase = false,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HypergridHopWarningCard(
                    audit = audit,
                    copyingToSuitcase = false,
                    suitcaseCopyNotice = null,
                    onCopyEligibleToSuitcase = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("hypergrid_hop_warning_card").assertExists()
        val _ = composeRule.onNodeWithText("Unloaded Travel Coat").assertExists()
        val _ = composeRule.onNodeWithText("Unresolved outfit link (target not loaded)").assertExists()
        composeRule.onNodeWithTag("hypergrid_copy_to_suitcase_button").assertDoesNotExist()
    }

    @Test
    fun hypergridHopWarningCardDisablesRetriesWhileRunningAndUpdatesAfterRemediation() {
        val suitcaseId = UUID.randomUUID()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Exportable Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_EXPORT,
        )
        val initialAudit = HypergridOutfitAuditResult(
            targetGridHost = "hg.osgrid.org:80",
            suitcaseFolderId = suitcaseId,
            auditedItemCount = 1,
            findings = listOf(
                HypergridAuditFinding(
                    cofEntry = item,
                    resolvedItem = item,
                    issues = setOf(HypergridAuditIssue.OUTSIDE_SUITCASE),
                    canCopyToSuitcase = true,
                ),
            ),
        )
        val clearedAudit = HypergridOutfitAuditResult(
            targetGridHost = "hg.osgrid.org:80",
            suitcaseFolderId = suitcaseId,
            auditedItemCount = 1,
            findings = emptyList(),
        )
        val auditState = androidx.compose.runtime.mutableStateOf(initialAudit)
        val runningState = androidx.compose.runtime.mutableStateOf(true)
        val noticeState = androidx.compose.runtime.mutableStateOf<String?>(null)
        var clicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val audit = auditState.value
                if (audit.hasWarnings) {
                    HypergridHopWarningCard(
                        audit = audit,
                        copyingToSuitcase = runningState.value,
                        suitcaseCopyNotice = noticeState.value,
                        onCopyEligibleToSuitcase = { clicks++ },
                    )
                }
            }
        }

        // Disabled while running -> click does not fire callback.
        val _ = composeRule.onNodeWithTag("hypergrid_copy_to_suitcase_button").performClick()
        assertEquals(0, clicks)

        // Partial notice renders when remediation reports failures.
        runningState.value = false
        noticeState.value = "Moved 1 to My Suitcase; 1 failed or locked"
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hypergrid_copy_to_suitcase_notice").assertExists()
        val _ = composeRule.onNodeWithText("Moved 1 to My Suitcase; 1 failed or locked").assertExists()

        // Warning card clears when audit has no more findings.
        auditState.value = clearedAudit
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hypergrid_hop_warning_card").assertDoesNotExist()
    }

    @Test
    fun hypergridHopWarningCardExposesHeadingAssertiveBodyPoliteNoticeAndUnmergedButton() {
        val suitcaseId = UUID.randomUUID()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Exportable Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_EXPORT,
        )
        val audit = HypergridOutfitAuditResult(
            targetGridHost = "hg.osgrid.org:80",
            suitcaseFolderId = suitcaseId,
            auditedItemCount = 1,
            findings = listOf(
                HypergridAuditFinding(
                    cofEntry = item,
                    resolvedItem = item,
                    issues = setOf(HypergridAuditIssue.OUTSIDE_SUITCASE),
                    canCopyToSuitcase = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HypergridHopWarningCard(
                    audit = audit,
                    copyingToSuitcase = false,
                    suitcaseCopyNotice = "Copied 1 item to My Suitcase",
                    onCopyEligibleToSuitcase = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hypergrid_hop_warning_title")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val _ = composeRule.onNodeWithTag("hypergrid_hop_warning_body")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("hypergrid_copy_to_suitcase_button")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        val _ = composeRule.onNodeWithTag("hypergrid_copy_to_suitcase_notice")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun hypergridHopWarningCardWrapsFindingAndCopyButtonTextWithoutTruncationAt2xFontScale() {
        val suitcaseId = UUID.randomUUID()
        val longItemName = "Exportable Victorian Explorer Expedition Boots Deluxe Edition"
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = longItemName,
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_EXPORT,
        )
        val audit = HypergridOutfitAuditResult(
            targetGridHost = "hg.osgrid.org:80",
            suitcaseFolderId = suitcaseId,
            auditedItemCount = 1,
            findings = listOf(
                HypergridAuditFinding(
                    cofEntry = item,
                    resolvedItem = item,
                    issues = setOf(
                        HypergridAuditIssue.OUTSIDE_SUITCASE,
                        HypergridAuditIssue.MISSING_EXPORT_PERMISSION,
                    ),
                    canCopyToSuitcase = true,
                ),
            ),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        HypergridHopWarningCard(
                            audit = audit,
                            copyingToSuitcase = false,
                            suitcaseCopyNotice = null,
                            onCopyEligibleToSuitcase = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val context = RuntimeEnvironment.getApplication()
        val expectedIssueLabel = context.getString(FeatureWorldToolsR.string.hypergrid_hop_issue_both)
        val expectedCopyLabel = context.getString(FeatureWorldToolsR.string.hypergrid_hop_copy_eligible, "1")

        fun assertTextWrapsWithoutTruncation(label: String, text: String, useUnmergedTree: Boolean = false) {
            val node = composeRule.onNodeWithText(text, useUnmergedTree = useUnmergedTree).assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            val getTextLayout = node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertTrue("Expected GetTextLayoutResult on $label", getTextLayout != null)
            val _ = getTextLayout?.invoke(layouts)
            assertTrue("Expected at least one TextLayoutResult on $label", layouts.isNotEmpty())
            assertTrue(
                "Expected $label not to clamp maxLines to 1",
                layouts.all { it.layoutInput.maxLines == Int.MAX_VALUE },
            )
            assertTrue(
                "Expected $label not to use TextOverflow.Ellipsis",
                layouts.all { it.layoutInput.overflow != TextOverflow.Ellipsis },
            )
            assertFalse(
                "Expected $label to wrap without truncation at 2.0x font scale",
                layouts.any { layout ->
                    layout.didOverflowHeight ||
                        (0 until layout.lineCount).any { line ->
                            layout.isLineEllipsized(line) ||
                                (layout.getLineRight(line) - layout.getLineLeft(line)) > layout.size.width + 1f
                        }
                },
            )
        }

        assertTextWrapsWithoutTruncation("finding displayName", longItemName)
        assertTextWrapsWithoutTruncation("finding issueLabel", expectedIssueLabel)
        assertTextWrapsWithoutTruncation("copy button label", expectedCopyLabel, useUnmergedTree = true)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun externalTeleportConfirmDialogExposesAssertiveBlockedReasonsForDisconnectedAndRlva() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        val stateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
        val restrictionsField = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply { isAccessible = true }
        val restrictionsFlow = restrictionsField.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        val previousState = stateFlow.value
        val previousRlvaEnabled = host.rlvaEnabled.value

        try {
            stateFlow.value = ConnectionState.DISCONNECTED
            host.setRlvaEnabled(false)
            host.session.rlva.clearAll()
            restrictionsFlow.value = emptyList()
            host.pendingTeleportPrompt.value = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ExternalTeleportConfirmDialog(host = host)
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("external_teleport_blocked_reason")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))

            composeRule.runOnIdle {
                stateFlow.value = ConnectionState.CONNECTED
                host.setRlvaEnabled(true)
                val _ = host.session.rlva.processCommand(UUID.randomUUID(), "Collar", "@tploc=n")
                restrictionsFlow.value = host.session.rlva.activeRestrictions()
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("external_teleport_blocked_reason")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        } finally {
            host.pendingTeleportPrompt.value = null
            host.session.rlva.clearAll()
            restrictionsFlow.value = emptyList()
            host.setRlvaEnabled(previousRlvaEnabled)
            stateFlow.value = previousState
        }
    }

    @Test
    fun offlineGridIarPanelRendersFoldersAndInvokesImport() {
        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val parsed = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = "Ada Creator",
            createdAtEpochSec = 1_700_000_000L,
            rootFolderId = rootId,
            folders = listOf(
                IarArchiveFolder(id = folderId, parentId = rootId, name = "Travel Outfits", path = "inventory/Travel Outfits"),
            ),
            items = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = folderId, name = "Space Coat", assetType = 5),
            ),
            assets = emptyMap(),
            assetEntryCount = 0,
        )
        var toggledId: UUID? = null
        var imported = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineGridIarPanelContent(
                    inspectedFileName = "creator-kit.iar",
                    inspectedIar = parsed,
                    selectedFolderIds = setOf(folderId),
                    iarWorking = false,
                    iarNotice = null,
                    onToggleFolder = { toggledId = it },
                    onInspectIarClick = {},
                    onImportSelectedClick = { imported = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_grid_iar_preview_card").assertExists()
        val _ = composeRule.onNodeWithText("Travel Outfits").assertExists()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_folder_$folderId").performClick()
        assertEquals(folderId, toggledId)
        val _ = composeRule.onNodeWithTag("offline_grid_iar_import_button").performClick()
        assertTrue(imported)
    }

    @Test
    fun offlineGridIarPanelDisablesImportAndShowsNoticeWhenServerStopped() {
        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val parsed = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = "Ada Creator",
            createdAtEpochSec = 1_700_000_000L,
            rootFolderId = rootId,
            folders = listOf(
                IarArchiveFolder(id = folderId, parentId = rootId, name = "Travel Outfits", path = "inventory/Travel Outfits"),
            ),
            items = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = folderId, name = "Space Coat", assetType = 5),
            ),
            assets = emptyMap(),
            assetEntryCount = 0,
        )
        var imported = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineGridIarPanelContent(
                    inspectedFileName = "creator-kit.iar",
                    inspectedIar = parsed,
                    selectedFolderIds = setOf(folderId),
                    iarWorking = false,
                    iarNotice = null,
                    serverRunning = false,
                    onToggleFolder = {},
                    onInspectIarClick = {},
                    onImportSelectedClick = { imported = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_grid_iar_server_required_notice").assertExists()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_import_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_import_button").performClick()
        assertFalse(imported)
    }

    @Test
    fun offlineGridIarPanelShowsServerRequiredNoticeForNonHostingStatuses() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineGridIarPanel(localStatus = LocalGridStatus.Starting)
            }
        }

        val _ = composeRule.onNodeWithTag("offline_grid_iar_server_required_notice").assertExists()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").assertIsEnabled()
    }

    @Test
    fun offlineGridIarPanelHidesServerRequiredNoticeWhenHosting() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineGridIarPanel(
                    localStatus = LocalGridStatus.Hosting(
                        loginUrl = "http://127.0.0.1:19000/login",
                        shareable = false,
                        inviteCode = null,
                    ),
                )
            }
        }

        composeRule.onNodeWithTag("offline_grid_iar_server_required_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").assertIsEnabled()
    }

    @Test
    fun formatIarImportErrorMapsServerNotRunningExceptionToLocalizedMessage() {
        val context = RuntimeEnvironment.getApplication()
        val expectedDetail = context.getString(R.string.offline_grid_iar_server_required)
        val expectedMessage = context.getString(R.string.offline_grid_iar_import_failed, expectedDetail)

        assertEquals(
            expectedMessage,
            formatIarImportError(context, LocalGridServerNotRunningException()),
        )
        assertEquals(
            expectedMessage,
            formatIarImportError(context, RuntimeException("wrapper", LocalGridServerNotRunningException())),
        )
    }

    @Test
    fun offlineGridIarPanelPassesTierLimitsAndClearsPreviewAfterSuccessfulImport() {
        val app = RuntimeEnvironment.getApplication()
        val uri = Uri.parse("content://app.linkpoint.test/wardrobe.iar")
        Shadows.shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(byteArrayOf(1, 2, 3)))

        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    val _ = dispatchResult(requestCode, uri)
                }
            }
        }

        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val parsed = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = "Ada Creator",
            createdAtEpochSec = 1_700_000_000L,
            rootFolderId = rootId,
            folders = listOf(
                IarArchiveFolder(id = folderId, parentId = rootId, name = "Travel Outfits", path = "inventory/Travel Outfits"),
            ),
            items = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = folderId, name = "Space Coat", assetType = 5),
            ),
            assets = emptyMap(),
            assetEntryCount = 1,
        )
        var capturedLimits: IarReadLimits? = null
        var importCalls = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridIarPanel(
                        localStatus = LocalGridStatus.Hosting(
                            loginUrl = "http://127.0.0.1:19000/login",
                            shareable = false,
                            inviteCode = null,
                        ),
                        inspector = { _, limits ->
                            capturedLimits = limits
                            parsed
                        },
                        importer = { _, _ ->
                            importCalls++
                            IarImportSummary(
                                importedFolderCount = 1,
                                importedItemCount = 1,
                                importedAssetCount = 1,
                                targetRootFolderId = rootId,
                            )
                        },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("offline_grid_iar_preview_card").assertExists()
                true
            }.getOrDefault(false)
        }
        assertEquals(LocalGridRuntime.resolveDeviceTierDefaults(app).iarReadLimits, capturedLimits)

        val _ = composeRule.onNodeWithTag("offline_grid_iar_import_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("offline_grid_iar_notice").assertExists()
                true
            }.getOrDefault(false)
        }
        assertEquals(1, importCalls)
        composeRule.onNodeWithTag("offline_grid_iar_preview_card").assertDoesNotExist()
        composeRule.onNodeWithTag("offline_grid_iar_import_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_notice").assertExists()
    }

    @Test
    fun offlineGridIarPanelDropsInspectedPreviewOnNormalAggressiveTrimAndLowMemory() {
        val app = RuntimeEnvironment.getApplication()
        val uri = Uri.parse("content://app.linkpoint.test/trim-wardrobe.iar")

        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    Shadows.shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(byteArrayOf(1, 2, 3)))
                    val _ = dispatchResult(requestCode, uri)
                }
            }
        }

        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val parsed = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = "Ada Creator",
            createdAtEpochSec = 1_700_000_000L,
            rootFolderId = rootId,
            folders = listOf(
                IarArchiveFolder(id = folderId, parentId = rootId, name = "Travel Outfits", path = "inventory/Travel Outfits"),
            ),
            items = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = folderId, name = "Space Coat", assetType = 5),
            ),
            assets = emptyMap(),
            assetEntryCount = 1,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridIarPanel(
                        localStatus = LocalGridStatus.Hosting(
                            loginUrl = "http://127.0.0.1:19000/login",
                            shareable = false,
                            inviteCode = null,
                        ),
                        inspector = { _, _ -> parsed },
                    )
                }
            }
        }

        fun inspectAndAwaitPreview() {
            val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("offline_grid_iar_preview_card").assertExists()
                    true
                }.getOrDefault(false)
            }
        }

        // MODERATE (level 5) preserves inspected preview.
        inspectAndAwaitPreview()
        composeRule.runOnUiThread { app.onTrimMemory(5) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_preview_card").assertExists()

        // NORMAL (level 10) drops inspected preview.
        composeRule.runOnUiThread { app.onTrimMemory(10) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("offline_grid_iar_preview_card").assertDoesNotExist()

        // AGGRESSIVE (TRIM_MEMORY_BACKGROUND) drops inspected preview.
        inspectAndAwaitPreview()
        composeRule.runOnUiThread { app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("offline_grid_iar_preview_card").assertDoesNotExist()

        // onLowMemory drops inspected preview.
        inspectAndAwaitPreview()
        composeRule.runOnUiThread { app.onLowMemory() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("offline_grid_iar_preview_card").assertDoesNotExist()
    }

    @Test
    fun offlineGridIarPanelDoesNotRepublishInspectionThatFinishesAfterTrim() {
        val app = RuntimeEnvironment.getApplication()
        val uri = Uri.parse("content://app.linkpoint.test/slow-wardrobe.iar")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    Shadows.shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(byteArrayOf(1)))
                    val _ = dispatchResult(requestCode, uri)
                }
            }
        }
        val parsed = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = null,
            createdAtEpochSec = null,
            rootFolderId = UUID.randomUUID(),
            folders = emptyList(),
            items = emptyList(),
            assets = emptyMap(),
            assetEntryCount = 0,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridIarPanel(
                        inspector = { _, _ ->
                            started.countDown()
                            try {
                                // Simulate a content provider that returns even after interruption.
                                try {
                                    check(release.await(5, TimeUnit.SECONDS))
                                } catch (_: InterruptedException) {
                                    check(release.await(5, TimeUnit.SECONDS))
                                }
                                parsed
                            } finally {
                                finished.countDown()
                            }
                        },
                    )
                }
            }
        }
        try {
            val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { started.count == 0L }
            composeRule.runOnUiThread { app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) }
            release.countDown()
            composeRule.waitUntil(timeoutMillis = 5_000L) { finished.count == 0L }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("offline_grid_iar_preview_card").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").assertIsEnabled()
        } finally {
            release.countDown()
        }
    }

    @Test
    fun offlineGridIarPanelRendersMoreThanEightFoldersWithRecursiveCountsAndBulkControls() {
        val rootId = UUID.randomUUID()
        val topFolders = (1..12).map { index ->
            val label = String.format(java.util.Locale.ROOT, "Folder %02d", index)
            IarArchiveFolder(
                id = UUID.randomUUID(),
                parentId = rootId,
                name = label,
                path = "inventory/$label",
            )
        }
        val nestedChildOfFirst = IarArchiveFolder(
            id = UUID.randomUUID(),
            parentId = topFolders[0].id,
            name = "Subfolder A",
            path = "inventory/Folder 01/Subfolder A",
        )
        val nestedGrandchildOfFirst = IarArchiveFolder(
            id = UUID.randomUUID(),
            parentId = nestedChildOfFirst.id,
            name = "Grandchild A",
            path = "inventory/Folder 01/Subfolder A/Grandchild A",
        )
        val nestedChildOfTwelfth = IarArchiveFolder(
            id = UUID.randomUUID(),
            parentId = topFolders[11].id,
            name = "Subfolder L",
            path = "inventory/Folder 12/Subfolder L",
        )
        val parsed = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = "Ada Creator",
            createdAtEpochSec = 1_700_000_000L,
            rootFolderId = rootId,
            folders = topFolders + listOf(nestedChildOfFirst, nestedGrandchildOfFirst, nestedChildOfTwelfth),
            items = listOf(
                // Folder 01 has 0 direct items and 2 nested descendant items.
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = nestedGrandchildOfFirst.id, name = "Nested Coat", assetType = 5),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = nestedGrandchildOfFirst.id, name = "Nested Boots", assetType = 5),
                // Folder 12 has 1 direct item and 1 nested child item.
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = topFolders[11].id, name = "Direct Lantern", assetType = 6),
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = nestedChildOfTwelfth.id, name = "Nested Lantern", assetType = 6),
            ),
            assets = emptyMap(),
            assetEntryCount = 0,
        )
        val selectedState = mutableStateOf(topFolders.mapTo(LinkedHashSet()) { it.id } as Set<UUID>)
        val workingState = mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineGridIarPanelContent(
                    inspectedFileName = "large-kit.iar",
                    inspectedIar = parsed,
                    selectedFolderIds = selectedState.value,
                    iarWorking = workingState.value,
                    iarNotice = null,
                    onToggleFolder = { id ->
                        selectedState.value = if (id in selectedState.value) {
                            selectedState.value - id
                        } else {
                            selectedState.value + id
                        }
                    },
                    onSelectAllFolders = {
                        selectedState.value = topFolders.mapTo(LinkedHashSet()) { it.id }
                    },
                    onSelectNoFolders = {
                        selectedState.value = emptySet()
                    },
                    onInspectIarClick = {},
                    onImportSelectedClick = {},
                )
            }
        }

        val app = RuntimeEnvironment.getApplication()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_selected_count")
            .assertTextEquals(app.getString(R.string.offline_grid_iar_selected_count, "12", "12"))
        val _ = composeRule.onNodeWithTag("offline_grid_iar_select_all_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_select_none_button").assertIsEnabled()

        // Recursive count on Folder 01 (0 direct items, 2 grandchild items).
        val _ = composeRule.onNodeWithTag("offline_grid_iar_folder_count_${topFolders[0].id}", useUnmergedTree = true)
            .assertTextEquals("2")

        // Folders beyond the 8th (e.g. Folder 09 and Folder 12) are present, scrollable, and toggleable.
        val ninthFolder = topFolders[8]
        val twelfthFolder = topFolders[11]
        val _ = composeRule.onNodeWithTag("offline_grid_iar_folder_${ninthFolder.id}")
            .performScrollTo()
            .assertExists()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_folder_count_${ninthFolder.id}", useUnmergedTree = true)
            .assertTextEquals("0")
        val _ = composeRule.onNodeWithTag("offline_grid_iar_folder_${twelfthFolder.id}")
            .performScrollTo()
            .assertExists()
            .performClick()
        assertFalse(twelfthFolder.id in selectedState.value)
        val _ = composeRule.onNodeWithTag("offline_grid_iar_folder_count_${twelfthFolder.id}", useUnmergedTree = true)
            .assertTextEquals("2")
        val _ = composeRule.onNodeWithTag("offline_grid_iar_selected_count")
            .assertTextEquals(app.getString(R.string.offline_grid_iar_selected_count, "11", "12"))

        // Select None clears all selections and disables Import and Select None.
        val _ = composeRule.onNodeWithTag("offline_grid_iar_select_none_button").performClick()
        assertTrue(selectedState.value.isEmpty())
        val _ = composeRule.onNodeWithTag("offline_grid_iar_selected_count")
            .assertTextEquals(app.getString(R.string.offline_grid_iar_selected_count, "0", "12"))
        val _ = composeRule.onNodeWithTag("offline_grid_iar_import_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_select_none_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_select_all_button").assertIsEnabled()

        // Select All re-selects all 12 folders and re-enables Import.
        val _ = composeRule.onNodeWithTag("offline_grid_iar_select_all_button").performClick()
        assertEquals(12, selectedState.value.size)
        val _ = composeRule.onNodeWithTag("offline_grid_iar_selected_count")
            .assertTextEquals(app.getString(R.string.offline_grid_iar_selected_count, "12", "12"))
        val _ = composeRule.onNodeWithTag("offline_grid_iar_import_button").assertIsEnabled()

        // Bulk controls are disabled while iarWorking is true even with partial selection.
        composeRule.runOnIdle {
            selectedState.value = setOf(topFolders[0].id)
            workingState.value = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_select_all_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_select_none_button").assertIsNotEnabled()
    }

    @Test
    fun offlineGridIarPanelStylesErrorAndSuccessNoticesWithPoliteLiveRegion() {
        val noticeState = mutableStateOf<String?>("IAR import failed: malformed archive")
        val isErrorState = mutableStateOf(true)
        var errorColor = Color.Unspecified
        var primaryColor = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                errorColor = MaterialTheme.colorScheme.error
                primaryColor = MaterialTheme.colorScheme.primary
                OfflineGridIarPanelContent(
                    inspectedFileName = null,
                    inspectedIar = null,
                    selectedFolderIds = emptySet(),
                    iarWorking = false,
                    iarNotice = noticeState.value,
                    iarNoticeIsError = isErrorState.value,
                    onToggleFolder = {},
                    onInspectIarClick = {},
                    onImportSelectedClick = {},
                )
            }
        }

        fun renderedNoticeColor(): Color {
            val node = composeRule.onNodeWithTag("offline_grid_iar_notice")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            val layouts = mutableListOf<TextLayoutResult>()
            val getTextLayout = node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertTrue("Expected GetTextLayoutResult on offline_grid_iar_notice", getTextLayout != null)
            val _ = getTextLayout?.invoke(layouts)
            assertTrue("Expected TextLayoutResult on offline_grid_iar_notice", layouts.isNotEmpty())
            return layouts.first().layoutInput.style.color
        }

        assertEquals(errorColor, renderedNoticeColor())

        composeRule.runOnIdle {
            noticeState.value = "Imported into Local Grid"
            isErrorState.value = false
        }
        composeRule.waitForIdle()
        assertEquals(primaryColor, renderedNoticeColor())
    }

    @Test
    fun offlineGridIarPanelRecoversWorkingStateAfterInspectAndImportCancellation() {
        val app = RuntimeEnvironment.getApplication()
        val uri = Uri.parse("content://app.linkpoint.test/cancel-wardrobe.iar")
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    Shadows.shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(byteArrayOf(1, 2)))
                    val _ = dispatchResult(requestCode, uri)
                }
            }
        }
        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val parsed = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = "Ada Creator",
            createdAtEpochSec = 1_700_000_000L,
            rootFolderId = rootId,
            folders = listOf(
                IarArchiveFolder(id = folderId, parentId = rootId, name = "Travel Outfits", path = "inventory/Travel Outfits"),
            ),
            items = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = folderId, name = "Space Coat", assetType = 5),
            ),
            assets = emptyMap(),
            assetEntryCount = 0,
        )
        var inspectAttempts = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridIarPanel(
                        localStatus = LocalGridStatus.Hosting(
                            loginUrl = "http://127.0.0.1:19000/login",
                            shareable = false,
                            inviteCode = null,
                        ),
                        inspector = { _, _ ->
                            inspectAttempts++
                            if (inspectAttempts == 1) {
                                throw CancellationException("inspect cancelled")
                            }
                            parsed
                        },
                        importer = { _, _ ->
                            throw CancellationException("import cancelled")
                        },
                    )
                }
            }
        }

        // 1. Inspect cancellation clears iarWorking so the inspect button is usable again.
        val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            inspectAttempts == 1 && runCatching {
                composeRule.onNodeWithTag("offline_grid_iar_loading").assertDoesNotExist()
                val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").assertIsEnabled()
                true
            }.getOrDefault(false)
        }

        // 2. Subsequent inspect succeeds and displays preview.
        val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("offline_grid_iar_preview_card").assertExists()
                true
            }.getOrDefault(false)
        }

        // 3. Import cancellation clears iarWorking and preserves the existing preview state.
        val _ = composeRule.onNodeWithTag("offline_grid_iar_import_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("offline_grid_iar_loading").assertDoesNotExist()
                val _ = composeRule.onNodeWithTag("offline_grid_iar_import_button").assertIsEnabled()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("offline_grid_iar_preview_card").assertExists()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_inspect_button").assertIsEnabled()
    }

    @Test
    fun offlineGridIarPanelAllowsImportForRootOnlyArchiveWithoutFolders() {
        val rootId = UUID.randomUUID()
        val rootOnly = IarInspectResult(
            majorVersion = 0,
            minorVersion = 3,
            creatorName = "Ada Creator",
            createdAtEpochSec = 1_700_000_000L,
            rootFolderId = rootId,
            folders = emptyList(),
            items = listOf(
                IarArchiveItem(id = UUID.randomUUID(), parentFolderId = rootId, name = "Root Notecard", assetType = 7),
            ),
            assets = emptyMap(),
            assetEntryCount = 0,
        )
        var imported = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineGridIarPanelContent(
                    inspectedFileName = "root-only.iar",
                    inspectedIar = rootOnly,
                    selectedFolderIds = emptySet(),
                    iarWorking = false,
                    iarNotice = null,
                    onToggleFolder = {},
                    onInspectIarClick = {},
                    onImportSelectedClick = { imported = true },
                )
            }
        }

        composeRule.onNodeWithTag("offline_grid_iar_select_all_button").assertDoesNotExist()
        composeRule.onNodeWithTag("offline_grid_iar_select_none_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_grid_iar_import_button")
            .assertIsEnabled()
            .performClick()
        assertTrue(imported)
    }

    private class FakeSuitcaseUdpSender(
        var onCopyItem: (UUID, UUID) -> String? = { _, _ -> UUID.randomUUID().toString() },
        var onMoveItem: (UUID, UUID) -> Unit = { _, _ -> },
    ) : UdpInventoryPacketSender {
        val copyCalls = mutableListOf<Pair<UUID, UUID>>()
        val moveCalls = mutableListOf<Pair<UUID, UUID>>()

        override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit

        override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit

        override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit

        override fun removeFolder(folderId: UUID) = Unit

        override fun purgeFolder(folderId: UUID) = Unit

        override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) {
            moveCalls += itemId to targetFolderId
            onMoveItem(itemId, targetFolderId)
        }

        override suspend fun copyItem(
            itemId: UUID,
            targetFolderId: UUID,
            newName: String,
            oldAgentId: UUID?,
        ): String? {
            copyCalls += itemId to targetFolderId
            return onCopyItem(itemId, targetFolderId)
        }

        override fun removeItem(itemId: UUID) = Unit
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlowValue(session: ViewerSession, fieldName: String, value: T): T {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        val flow = field.get(session) as MutableStateFlow<T>
        val previous = flow.value
        flow.value = value
        return previous
    }

    private fun newSuitcaseTestUiState(target: InventoryTarget): InventoryUiState = InventoryUiState(
        initialLayoutMode = InventoryLayoutMode.LIST,
        onPersistLayoutMode = {},
        initialRecentsStripCollapsed = false,
        onPersistRecentsStripCollapsed = {},
        getLastFailedRefreshFolderId = { null },
        setLastFailedRefreshFolderId = {},
        getNotecardEditorMode = { null },
        setNotecardEditorMode = {},
        getLinkManagerRequest = { null },
        setLinkManagerRequest = {},
    ).apply {
        activeSheetTarget = target
    }

    private fun runWithSuitcaseActionSheet(
        inv: InventoryState,
        item: InventoryItem,
        sender: FakeSuitcaseUdpSender,
        block: (
            app: TestLinkpointApp,
            uiState: InventoryUiState,
            snack: SnackbarHostState,
        ) -> Unit,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousState = setSessionFlowValue(host.session, "_state", ConnectionState.CONNECTED)
        val previousProfile = setSessionFlowValue(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(platform = GridPlatform.OPENSIM),
        )
        val previousInventory = setSessionFlowValue(host.session, "_inventory", inv)
        val previousRlvaEnabled = host.rlvaEnabled.value
        val agentIdField = ViewerSession::class.java.getDeclaredField("agentIdBacking").apply {
            isAccessible = true
        }
        val previousAgentId = agentIdField.get(host.session)
        val repoField = ViewerSession::class.java.getDeclaredField("inventoryRepoOverrideForTest").apply {
            isAccessible = true
        }
        val previousRepoOverride = repoField.get(host.session)
        agentIdField.set(host.session, UUID.randomUUID())
        host.setRlvaEnabled(false)
        host.inventoryUndoCoordinator.clear()
        repoField.set(
            host.session,
            InventoryRepository(
                aisClient = null,
                udpDataSource = UdpInventoryDataSource(packetSender = sender),
            ),
        )

        val uiState = newSuitcaseTestUiState(InventoryTarget.Item(item))
        lateinit var snackHostState: SnackbarHostState

        try {
            composeRule.setContent {
                val uiScope = rememberCoroutineScope()
                val snack = remember { SnackbarHostState() }
                snackHostState = snack
                val undoLabel = app.getString(UiComponentsR.string.shell_undo_action)
                val runMutation: (String, suspend () -> Unit) -> Unit = { actionLabel, mutationBlock ->
                    launchInventoryMutation(
                        ctx = app,
                        uiScope = uiScope,
                        uiState = uiState,
                        actionLabel = actionLabel,
                        isConnected = { host.session.state.value == ConnectionState.CONNECTED },
                        block = mutationBlock,
                    )
                }
                val runReversibleMutation: (String, InventoryUndoCommand, String, suspend () -> Unit) -> Unit =
                    { actionLabel, command, snackbarMessage, mutationBlock ->
                        launchInventoryMutation(
                            ctx = app,
                            uiScope = uiScope,
                            uiState = uiState,
                            actionLabel = actionLabel,
                            isConnected = { host.session.state.value == ConnectionState.CONNECTED },
                            onSuccess = {
                                host.inventoryUndoCoordinator.record(command)
                                val _ = uiScope.launch {
                                    val _ = showUndoSnackbar(
                                        hostState = snack,
                                        message = snackbarMessage,
                                        undoLabel = undoLabel,
                                        onUndo = {},
                                    )
                                }
                            },
                            block = mutationBlock,
                        )
                    }
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryContextualActionSheetHost(
                        host = host,
                        ctx = app,
                        uiState = uiState,
                        inv = inv,
                        isOutfitSwapBusy = false,
                        crawlProgress = InventoryCrawlProgress(),
                        uiScope = uiScope,
                        filterState = InventoryFilterState(),
                        hasPersistedLastLogoff = false,
                        clearActiveSelection = {},
                        clearSearchAndFilters = {},
                        applyFindOriginalResolution = {},
                        runMutation = runMutation,
                        runReversibleMutation = runReversibleMutation,
                        onPasteClipboard = {},
                        onPasteClipboardAsLink = {},
                        folders = inv.folders.values.toList(),
                        items = listOf(item),
                    )
                    SnackbarHost(hostState = snack)
                }
            }
            composeRule.waitForIdle()
            block(app, uiState, snackHostState)
        } finally {
            host.inventoryUndoCoordinator.clear()
            repoField.set(host.session, previousRepoOverride)
            agentIdField.set(host.session, previousAgentId)
            host.setRlvaEnabled(previousRlvaEnabled)
            val _ = setSessionFlowValue(host.session, "_inventory", previousInventory)
            val _ = setSessionFlowValue(host.session, "_gridCapabilityProfile", previousProfile)
            val _ = setSessionFlowValue(host.session, "_state", previousState)
        }
    }

    @Test
    fun suitcaseCopyActionSetsOutfitNoticeOnSuccess() {
        val rootId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = clothingId,
            name = "Exportable Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_EXPORT,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
            ),
            items = mapOf(clothingId to listOf(item)),
            loaded = setOf(rootId, clothingId, suitcaseId),
        )
        val sender = FakeSuitcaseUdpSender()

        runWithSuitcaseActionSheet(inv = inv, item = item, sender = sender) { app, uiState, _ ->
            val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_grid_and_dual_pane")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_sheet_copy_to_suitcase")
                .performScrollTo()
                .performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                !uiState.mutationBusy && uiState.outfitNotice != null
            }

            assertEquals(listOf(item.id to suitcaseId), sender.copyCalls)
            assertEquals(
                app.getString(FeatureInventoryR.string.inventory_copied_to_suitcase_notice, LocaleFormatters.isolateBidi(item.name)),
                uiState.outfitNotice,
            )
            assertNull(uiState.error)
            assertTrue(app.host.inventoryUndoCoordinator.state.value.undoStack.isEmpty())
        }
    }

    @Test
    fun suitcaseMoveActionRecordsUndoCommandAndShowsUndoSnackbarForValidParent() {
        val rootId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = clothingId,
            name = "Exportable Jacket",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_EXPORT,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                suitcaseId to InventoryFolder(suitcaseId, rootId, "   ", ViewerSession.FT_SUITCASE, 1),
            ),
            items = mapOf(clothingId to listOf(item)),
            loaded = setOf(rootId, clothingId, suitcaseId),
        )
        val sender = FakeSuitcaseUdpSender()

        runWithSuitcaseActionSheet(inv = inv, item = item, sender = sender) { app, uiState, snack ->
            val expectedNotice = app.getString(
                FeatureInventoryR.string.inventory_moved_to_suitcase_notice,
                LocaleFormatters.isolateBidi(item.name),
            )
            val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_grid_and_dual_pane")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_sheet_move_to_suitcase")
                .performScrollTo()
                .performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                !uiState.mutationBusy &&
                    app.host.inventoryUndoCoordinator.state.value.peekUndo != null &&
                    snack.currentSnackbarData != null
            }

            assertEquals(listOf(item.id to suitcaseId), sender.moveCalls)
            assertEquals(
                InventoryUndoCommand.Move(
                    entries = listOf(
                        InventoryUndoCommand.MovedEntry(
                            id = item.id,
                            isFolder = false,
                            name = item.name,
                            previousParentId = clothingId,
                        ),
                    ),
                    destinationFolderId = suitcaseId,
                    destinationName = "My Suitcase",
                ),
                app.host.inventoryUndoCoordinator.state.value.peekUndo,
            )
            assertEquals(expectedNotice, snack.currentSnackbarData?.visuals?.message)
            assertEquals(app.getString(UiComponentsR.string.shell_undo_action), snack.currentSnackbarData?.visuals?.actionLabel)
            assertNull(uiState.outfitNotice)
            assertNull(uiState.error)
        }
    }

    @Test
    fun suitcaseMoveActionFallsBackToOutfitNoticeWhenParentIsInvalidUndoDestination() {
        val rootId = UUID.randomUUID()
        val missingParentId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = missingParentId,
            name = "Orphaned Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_EXPORT,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
            ),
            items = mapOf(missingParentId to listOf(item)),
            loaded = setOf(rootId, suitcaseId),
        )
        val sender = FakeSuitcaseUdpSender()

        runWithSuitcaseActionSheet(inv = inv, item = item, sender = sender) { app, uiState, snack ->
            val expectedNotice = app.getString(
                FeatureInventoryR.string.inventory_moved_to_suitcase_notice,
                LocaleFormatters.isolateBidi(item.name),
            )
            val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_grid_and_dual_pane")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_sheet_move_to_suitcase")
                .performScrollTo()
                .performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                !uiState.mutationBusy && uiState.outfitNotice != null
            }

            assertEquals(listOf(item.id to suitcaseId), sender.moveCalls)
            assertEquals(expectedNotice, uiState.outfitNotice)
            assertTrue(app.host.inventoryUndoCoordinator.state.value.undoStack.isEmpty())
            assertNull(snack.currentSnackbarData)
            assertNull(uiState.error)
        }
    }

    @Test
    fun suitcaseCopyAndMoveExceptionsUseGrammaticalFallbackErrorsWithoutNoticeOrUndo() {
        val rootId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = clothingId,
            name = "Exportable Hat",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_EXPORT,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
            ),
            items = mapOf(clothingId to listOf(item)),
            loaded = setOf(rootId, clothingId, suitcaseId),
        )
        val sender = FakeSuitcaseUdpSender(
            onCopyItem = { _, _ -> throw IllegalStateException("copy failure") },
            onMoveItem = { _, _ -> throw IllegalStateException("move failure") },
        )

        runWithSuitcaseActionSheet(inv = inv, item = item, sender = sender) { app, uiState, snack ->
            val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_grid_and_dual_pane")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_sheet_copy_to_suitcase")
                .performScrollTo()
                .performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                !uiState.mutationBusy && uiState.error != null
            }

            assertEquals("Could not copy to My Suitcase", uiState.error)
            assertNull(uiState.outfitNotice)
            assertTrue(app.host.inventoryUndoCoordinator.state.value.undoStack.isEmpty())
            assertNull(snack.currentSnackbarData)

            composeRule.runOnIdle {
                uiState.error = null
                uiState.activeSheetTarget = InventoryTarget.Item(item)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_grid_and_dual_pane")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_sheet_move_to_suitcase")
                .performScrollTo()
                .performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                !uiState.mutationBusy && uiState.error != null
            }

            assertEquals("Could not move to My Suitcase", uiState.error)
            assertNull(uiState.outfitNotice)
            assertTrue(app.host.inventoryUndoCoordinator.state.value.undoStack.isEmpty())
            assertNull(snack.currentSnackbarData)
        }
    }
}
