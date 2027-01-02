package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.HypergridPassportReducer
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.settings.R as FeatureSettingsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TieredUndoAndConfirmGuardsComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                when (name) {
                    "shell_undo_action" -> UiComponentsR.string.alpha_body_map_undo_cd

                    else -> {
                        val id = app.resources.getIdentifier(name, "string", app.packageName)
                        if (id != 0) id else FeatureSettingsR.string.theme_studio_sheet_title
                    }
                }
            },
            pluralProvider = { name ->
                val id = app.resources.getIdentifier(name, "plurals", app.packageName)
                if (id != 0) id else UiComponentsR.plurals.chat_jump_to_bottom_new_messages
            },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private fun createHost(
        prefsName: String,
        initialGridKey: String = Grid.AGNI.key,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().putString("grid", initialGridKey).commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Test
    fun rlvaSettingsAccountScopeBannerConfirmsBeforeResetting() {
        val host = createHost("rlva_banner_confirm_prefs")
        try {
            host.prefs.gridKey = Grid.AGNI.key
            host.prefs.rememberedName = "Luna Vance"
            host.reloadAccountScopedPreferencesFromStore()
            host.setRlvaEnabled(true)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val lovenseConfig by host.lovenseConfig.collectAsStateWithLifecycle()
                    val state = rememberSettingsScreenState(lovenseConfig)
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        SettingsAdvancedRlvaPanel(
                            host = host,
                            state = state,
                            rlvaEnabled = true,
                            rlvaRestrictions = emptyList(),
                            advancedSubtitle = "RLVa",
                            accentColor = MaterialTheme.colorScheme.primary,
                            buttonShape = MaterialTheme.shapes.medium,
                            collapsible = false,
                            expanded = true,
                            onToggleExpanded = {},
                            collapseToggleTestTag = "rlva_collapse",
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("rlva_account_scope_reset")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Reset RLVa settings?").assertIsDisplayed()
            composeRule.onNodeWithTag("confirm_destructive_dismiss")
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertTrue(host.rlvaEnabled.value)

            composeRule.onNodeWithTag("rlva_account_scope_reset")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("confirm_destructive_confirm")
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertFalse(host.rlvaEnabled.value)
        } finally {
            host.close()
        }
    }

    @Test
    fun hypergridPassportRowRemovalShowsUndoSnackbarAndRestoresMetadata() {
        val host = createHost("passport_undo_prefs", initialGridKey = Grid.OSGRID.key)
        try {
            host.prefs.gridKey = Grid.OSGRID.key
            host.prefs.rememberedName = "Hypergrid Traveler"
            host.reloadAccountScopedPreferencesFromStore()
            host.hypergridPassportController.bindAccount(host.activeAccountKey())
            host.hypergridPassportController.ensureHydrated()
            host.hypergridPassportController.recordCrossGridArrival(
                gridHost = "grid.kitely.com:8002",
                regionName = "Kitely Welcome Center",
                x = 128,
                y = 128,
                z = 25,
            )
            host.hypergridPassportController.recordCrossGridArrival(
                gridHost = "grid.kitely.com:8002",
                regionName = "Kitely Welcome Center",
                x = 128,
                y = 128,
                z = 25,
            )
            val entryId = HypergridPassportReducer.canonicalEntryId("grid.kitely.com:8002", "Kitely Welcome Center")
            host.hypergridPassportController.togglePin(entryId)
            val before = host.hypergridPassportController.state.value.entries.first { it.id == entryId }
            assertEquals(2, before.visitCount)
            assertTrue(before.pinned)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val snackbarHostState = remember { SnackbarHostState() }
                    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                        Box(Modifier.fillMaxSize()) {
                            HelpAndGridStatusScreen(
                                host = host,
                                onOpenDiagnostics = {},
                                modifier = Modifier.fillMaxSize(),
                            )
                            LinkpointSnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("help_grid_status_screen")
                .performScrollToKey("hypergrid_passport")
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("help_hypergrid_passport_remove_$entryId")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            assertTrue(host.hypergridPassportController.state.value.entries.none { it.id == entryId })

            // Tapping Undo restores the entry with its original pin state and visit count
            composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            val restored = host.hypergridPassportController.state.value.entries.firstOrNull { it.id == entryId }
            assertEquals(before, restored)
        } finally {
            host.close()
        }
    }

    @Test
    fun bugReportRowDeleteButtonConfirmsNamingReportBeforeDeleting() {
        val host = createHost("bug_report_delete_confirm_prefs")
        try {
            host.bugReporter.captureException(
                throwable = IllegalStateException("Synthetic attachment offset"),
                title = "Avatar Attachment Drift",
                syncToDisk = true,
            )
            val report = host.bugReporter.reports.value.first { it.title == "Avatar Attachment Drift" }

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val fallbackSnack = remember { SnackbarHostState() }
                    val reports by host.bugReporter.reports.collectAsStateWithLifecycle()
                    val density = LocalLinkpointLook.current.densityTokens
                    val sectionState = DiagnosticsSectionsState(
                        host = host,
                        ctx = ApplicationProvider.getApplicationContext(),
                        cs = MaterialTheme.colorScheme,
                        extra = LocalLinkpoint.current,
                        scope = rememberCoroutineScope(),
                        session = host.session,
                        connState = host.session.state.value,
                        region = host.session.region.value,
                        caps = host.session.capabilities.value,
                        reports = reports,
                        profileReports = reports,
                        filteredReports = reports,
                        pendingCount = reports.size,
                        sentCount = 0,
                        failedCount = 0,
                        autoCapture = true,
                        autoUpload = false,
                        autoSaveDownloads = false,
                        uploadingReports = false,
                        lastUploadSummary = null,
                        lastDownloadsExport = null,
                        savedEndpoint = "",
                        cachedViewportSnap = null,
                        activeSnapshot = null,
                        density = density,
                        customGrids = emptyList(),
                        gridProfileFilter = null,
                        clipboard = LocalClipboard.current,
                        listSpacing = density.listSpacing,
                        cardPadding = density.cardPadding,
                        snack = fallbackSnack,
                        pickSnapshot = {},
                        getEndpointDraft = { "" },
                        setEndpointDraft = {},
                        getManualTitle = { "" },
                        setManualTitle = {},
                        getManualNotes = { "" },
                        setManualNotes = {},
                        getIncludeFull3dScene = { false },
                        setIncludeFull3dScene = {},
                        getIncludeSnapshotAttachment = { false },
                        setIncludeSnapshotAttachment = {},
                        getPickedSnapshot = { null },
                        setPickedSnapshot = {},
                        getSubmittingManualReport = { false },
                        setSubmittingManualReport = {},
                        getSeverityFilter = { null },
                        setSeverityFilter = {},
                        getStatusNotice = { null },
                        setStatusNotice = {},
                    )
                    DiagnosticsAndBugReportsListHost(
                        sectionState = sectionState,
                        simTelemetry = SimTelemetry(),
                        networkTelemetry = null,
                        assetTelemetry = null,
                        telemetryNowMs = 1_000L,
                        cacheBytes = 0L,
                        materialRecords = emptyList(),
                        expandedReportId = null,
                        onExpandedReportIdChange = {},
                        hostSnack = null,
                        fallbackSnack = fallbackSnack,
                        showClearShaderCacheConfirm = false,
                        onShowClearShaderCacheConfirmChange = {},
                        onCacheBytesCleared = {},
                    )
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("diagnostics_bug_list")
                .performScrollToKey(report.id)
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("bug_card_delete_${report.fingerprint}")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            // Dialog names the report and dismissing preserves it
            composeRule.onNodeWithText("Delete saved bug report?").assertIsDisplayed()
            composeRule.onNodeWithText("Permanently delete \"Avatar Attachment Drift\"", substring = true).assertIsDisplayed()
            composeRule.onNodeWithTag("bug_report_delete_dismiss")
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertTrue(host.bugReporter.reports.value.any { it.id == report.id })

            // Confirming deletes the report
            composeRule.onNodeWithTag("bug_card_delete_${report.fingerprint}").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("bug_report_delete_confirm")
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertFalse(host.bugReporter.reports.value.any { it.id == report.id })
        } finally {
            host.close()
        }
    }
}
