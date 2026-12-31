package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheOverview
import app.linkpoint.core.cache.GridCacheSummary
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.sim.LocalGridAccountInfo
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.StudioJournalEntry
import app.linkpoint.core.sim.StudioProjectRecoveryResult
import app.linkpoint.core.sim.StudioProjectRecoveryStatus
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.resolveTerminalCrtBorderColor
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineGridControlCardsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun sharedCacheSliderCurveAndUtilizationHelpersAreBounded() {
        assertEquals(0f, mbToSliderPosition(AssetCacheManager.MIN_TOTAL_CACHE_MB), 0.001f)
        assertEquals(1f, mbToSliderPosition(AssetCacheManager.MAX_TOTAL_CACHE_MB), 0.001f)
        assertEquals(AssetCacheManager.MIN_TOTAL_CACHE_MB, sliderPositionToMb(0f))
        assertEquals(AssetCacheManager.MAX_TOTAL_CACHE_MB, sliderPositionToMb(1f))

        val midMb = sliderPositionToMb(0.5f)
        assertTrue(
            "Midpoint budget $midMb should lie strictly between min and max",
            midMb in (AssetCacheManager.MIN_TOTAL_CACHE_MB + 1) until AssetCacheManager.MAX_TOTAL_CACHE_MB,
        )

        val halfUsed = computeCacheUtilizationFraction(
            usedBytes = 512L * AssetCacheManager.BYTES_PER_MIB,
            limitMb = 1024,
        )
        assertEquals(0.5f, halfUsed, 0.001f)
        assertEquals(
            1f,
            computeCacheUtilizationFraction(
                usedBytes = 2048L * AssetCacheManager.BYTES_PER_MIB,
                limitMb = 512,
            ),
            0.001f,
        )
    }

    @Test
    fun recoveryProgressAndUploadSpecHelpersMapExpectedStates() {
        assertEquals(0f, computeRecoveryProgress(AutoReconnectState.Idle), 0.001f)
        assertEquals(0.4f, computeRecoveryProgress(AutoReconnectState.Scheduled(4, 10, 8_000L)), 0.001f)
        assertEquals(0.7f, computeRecoveryProgress(AutoReconnectState.Attempting(7, 10)), 0.001f)
        assertEquals(1f, computeRecoveryProgress(AutoReconnectState.Exhausted(10)), 0.001f)

        assertTrue(shouldShowOfflineGridRecoveryCard(LocalGridStatus.Stopped, AutoReconnectState.Idle))
        assertTrue(
            shouldShowOfflineGridRecoveryCard(
                LocalGridStatus.Hosting("http://127.0.0.1:9000/login", false, null),
                AutoReconnectState.Scheduled(2, 10, 4_000L),
            ),
        )
        assertFalse(
            shouldShowOfflineGridRecoveryCard(
                LocalGridStatus.Hosting("http://127.0.0.1:9000/login", false, null),
                AutoReconnectState.Idle,
            ),
        )

        assertEquals("mesh", mapStagedAssetUploadSpec("Mesh").assetType)
        assertEquals("sound", mapStagedAssetUploadSpec("Sound").assetType)
        assertEquals("animatn", mapStagedAssetUploadSpec("Animation").assetType)
        assertEquals("lsltext", mapStagedAssetUploadSpec("Script").assetType)
        assertEquals("texture", mapStagedAssetUploadSpec("Texture").assetType)
    }

    @Test
    fun statusTabShowsHeroCardWithLivePillActiveUserAndAccountSetupShortcut() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousStatus = LocalGridRuntime.status.value
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, "status")
        LocalGridRuntime.update(LocalGridStatus.Stopped)

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OfflineGridScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("offline_grid_hero_card").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_hero_status_pill").assertIsDisplayed()
            val _ = composeRule.onNodeWithText(app.getString(R.string.offline_grid_status_offline_pill)).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_hero_active_resident").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_hero_toggle_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("offline_grid_hero_account_setup_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            // Stopped server reveals the Automated Recovery card too.
            val _ = composeRule.onNodeWithTag("offline_grid_recovery_card").performScrollTo().assertIsDisplayed()

            // Transition to Hosting -> pill updates to ONLINE and recovery card hides when idle.
            composeRule.runOnUiThread {
                LocalGridRuntime.update(
                    LocalGridStatus.Hosting("http://127.0.0.1:9000/login", shareable = false, inviteCode = null),
                )
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(app.getString(R.string.offline_grid_status_online_pill)).assertIsDisplayed()
            composeRule.onNodeWithTag("offline_grid_recovery_card").assertDoesNotExist()

            // Tapping ACCOUNT SETUP switches active sub-view to "account".
            val _ = composeRule.onNodeWithTag("offline_grid_hero_account_setup_button").performClick()
            composeRule.waitForIdle()
            assertEquals("account", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_OFFLINE_GRID])
        } finally {
            LocalGridRuntime.update(previousStatus)
            host.subViews.reset()
        }
    }

    @Test
    fun recoveryCardShowsBackoffProgressAndTriggersRetryAndCancelActions() {
        var retried = 0
        var cancelled = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridRecoveryCard(
                        localStatus = LocalGridStatus.Stopped,
                        autoReconnectState = AutoReconnectState.Scheduled(
                            attempt = 3,
                            maxAttempts = 10,
                            delayMs = 8_000L,
                        ),
                        onRetryNow = { retried++ },
                        onCancelRecovery = { cancelled++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_grid_recovery_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_grid_recovery_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_grid_recovery_progress")
            .assertIsDisplayed()
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo,
                    ProgressBarRangeInfo(current = 0.3f, range = 0f..1f),
                ),
            )
        val _ = composeRule.onNodeWithTag("offline_grid_recovery_retry_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("offline_grid_recovery_cancel_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, retried)
        assertEquals(1, cancelled)
    }

    @Test
    fun oarPreviewCardRendersAndUpdatesArchiveMetadata() {
        var preview by mutableStateOf(
            OfflineGridOarPreview(
                fileName = "sandbox-backup.oar",
                regionName = "Linkpoint Local",
                gridX = 1000,
                gridY = 1000,
                primCount = 12,
                assetEntryCount = 4,
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridOarPreviewCard(preview = preview)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_grid_oar_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Archive: sandbox-backup.oar").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Region: Linkpoint Local").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Coordinates: 1000, 1000").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Prims: 12").assertIsDisplayed()

        composeRule.runOnUiThread {
            preview = preview.copy(
                fileName = "castle-v2.oar",
                regionName = "Emerald Isle",
                primCount = 48,
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Archive: castle-v2.oar").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Region: Emerald Isle").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Prims: 48").assertIsDisplayed()
    }

    @Test
    fun assetUploadCenterStagesAssetsAndHandlesOfflinePrompt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var staged by mutableStateOf<List<StagedOfflineAsset>>(emptyList())
        val sampleAssetId = UUID.fromString("11111111-2222-3333-4444-555555555555")

        // Offline mode: tapping UPLOAD TO SL shows sign-in prompt and never calls upload.
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridAssetUploadCard(
                        host = host,
                        stagedAssets = staged,
                        onStageAsset = { title, type ->
                            staged = staged + StagedOfflineAsset(
                                id = sampleAssetId,
                                title = title,
                                assetType = type,
                                sizeBytes = mapStagedAssetUploadSpec(type).defaultSizeBytes,
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("offline_grid_asset_title_input").performTextInput("Brick Wall")
        composeRule.onNodeWithTag("offline_grid_asset_type_input").performTextInput("Texture")
        val _ = composeRule.onNodeWithTag("offline_grid_asset_add_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, staged.size)
        val _ = composeRule.onNodeWithText("Brick Wall").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("UUID: $sampleAssetId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_grid_asset_upload_$sampleAssetId")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(
            app.getString(R.string.offline_grid_asset_upload_offline_prompt),
        ).assertIsDisplayed()
    }

    @Test
    fun assetUploadCenterEnforcesTwoStepFeeConfirmationWhenConnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val sampleAssetId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val uploadedAssetId = UUID.fromString("77777777-8888-9999-aaaa-bbbbbbbbbbbb")
        var quoteRequests = 0
        var confirmedUploads = 0
        val staged = listOf(
            StagedOfflineAsset(
                id = sampleAssetId,
                title = "Brick Wall",
                assetType = "Texture",
                sizeBytes = mapStagedAssetUploadSpec("Texture").defaultSizeBytes,
            ),
        )
        val sampleQuote = AssetUploadQuote(
            assetType = "texture",
            inventoryType = "texture",
            assetTypeCode = 0,
            invTypeCode = 0,
            folderId = UUID(0, 0),
            name = "Brick Wall",
            description = "Uploaded from Linkpoint",
            nextOwnerMask = 581632,
            uploaderUrl = "https://sim.example.test/upload",
            uploadPrice = 10,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridAssetUploadCard(
                        host = host,
                        stagedAssets = staged,
                        onStageAsset = { _, _ -> },
                        onRequestUploadQuote = { _, _ ->
                            quoteRequests++
                            sampleQuote
                        },
                        onConfirmUpload = { _, _ ->
                            confirmedUploads++
                            AssetUploadResult(
                                assetId = uploadedAssetId,
                                inventoryItemId = UUID.randomUUID(),
                                folderId = UUID(0, 0),
                                uploadPrice = 10,
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_grid_asset_upload_$sampleAssetId").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { quoteRequests == 1 }
        composeRule.waitForIdle()

        // Confirm dialog is shown and confirmAssetUpload has NOT been called yet.
        assertEquals(0, confirmedUploads)
        val _ = composeRule.onNodeWithTag("offline_grid_asset_fee_confirm_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_grid_asset_fee_confirm").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { confirmedUploads == 1 }
        composeRule.waitForIdle()

        assertEquals(1, confirmedUploads)
        val _ = composeRule.onNodeWithText(
            app.getString(R.string.offline_grid_asset_upload_succeeded, "Brick Wall", uploadedAssetId.toString()),
        ).assertIsDisplayed()
    }

    @Test
    fun assetUploadConfirmationFailureDismissesDialogAndShowsSanitizedAssertiveError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val sampleAssetId = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val rawDetail = "HTTP 502 raw internal uploader error token-991"
        val confirmFailure = IllegalStateException(rawDetail)
        var quoteRequests = 0
        var confirmAttempts = 0
        val staged = listOf(
            StagedOfflineAsset(
                id = sampleAssetId,
                title = "Brick Wall",
                assetType = "Texture",
                sizeBytes = mapStagedAssetUploadSpec("Texture").defaultSizeBytes,
            ),
        )
        val sampleQuote = AssetUploadQuote(
            assetType = "texture",
            inventoryType = "texture",
            assetTypeCode = 0,
            invTypeCode = 0,
            folderId = UUID(0, 0),
            name = "Brick Wall",
            description = "Uploaded from Linkpoint",
            nextOwnerMask = 581632,
            uploaderUrl = "https://sim.example.test/upload",
            uploadPrice = 10,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridAssetUploadCard(
                        host = host,
                        stagedAssets = staged,
                        onStageAsset = { _, _ -> },
                        onRequestUploadQuote = { _, _ ->
                            quoteRequests++
                            sampleQuote
                        },
                        onConfirmUpload = { _, _ ->
                            confirmAttempts++
                            throw confirmFailure
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_grid_asset_upload_$sampleAssetId").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { quoteRequests == 1 }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_grid_asset_fee_confirm_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_grid_asset_fee_confirm").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { confirmAttempts == 1 }
        composeRule.waitForIdle()

        // Confirmation failure dismisses the fee modal and reveals the sanitized parent error banner.
        composeRule.onNodeWithTag("offline_grid_asset_fee_confirm_dialog").assertDoesNotExist()
        val expectedNotice = app.getString(
            R.string.offline_grid_asset_upload_failed,
            confirmFailure.toUserFacingError(
                context = app,
                fallbackResId = R.string.shell_dest_unknown_error,
                logTag = "OfflineGridUpload",
            ),
        )
        val _ = composeRule.onNodeWithTag("offline_grid_asset_upload_notice")
            .assertIsDisplayed()
            .assertTextContains(expectedNotice)
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.LiveRegion,
                    LiveRegionMode.Assertive,
                ),
            )
        composeRule.onNodeWithText(rawDetail, substring = true).assertDoesNotExist()
        // Upload button re-enables so the user can request a fresh quote.
        val _ = composeRule.onNodeWithTag("offline_grid_asset_upload_$sampleAssetId").assertIsEnabled()
    }

    @Test
    fun assetUploadQuoteFailureShowsSanitizedAssertiveErrorWithoutOpeningDialog() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val sampleAssetId = UUID.fromString("44444444-5555-6666-7777-888888888888")
        val rawDetail = "raw internal quote failure token-882"
        val quoteFailure = IllegalStateException(rawDetail)
        var quoteAttempts = 0
        val staged = listOf(
            StagedOfflineAsset(
                id = sampleAssetId,
                title = "Stone Arch",
                assetType = "Mesh",
                sizeBytes = mapStagedAssetUploadSpec("Mesh").defaultSizeBytes,
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridAssetUploadCard(
                        host = host,
                        stagedAssets = staged,
                        onStageAsset = { _, _ -> },
                        onRequestUploadQuote = { _, _ ->
                            quoteAttempts++
                            throw quoteFailure
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_grid_asset_upload_$sampleAssetId").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { quoteAttempts == 1 }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("offline_grid_asset_fee_confirm_dialog").assertDoesNotExist()
        val expectedNotice = app.getString(
            R.string.offline_grid_asset_upload_failed,
            quoteFailure.toUserFacingError(
                context = app,
                fallbackResId = R.string.shell_dest_unknown_error,
                logTag = "OfflineGridUpload",
            ),
        )
        val _ = composeRule.onNodeWithTag("offline_grid_asset_upload_notice")
            .assertIsDisplayed()
            .assertTextContains(expectedNotice)
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.LiveRegion,
                    LiveRegionMode.Assertive,
                ),
            )
        composeRule.onNodeWithText(rawDetail, substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_grid_asset_upload_$sampleAssetId").assertIsEnabled()
    }

    @Test
    fun cacheTabSliderUpdatesGaugeAndPersistsLimitToViewerHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalLimitMb = host.cacheTotalLimitMb.value
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, "cache")

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OfflineGridScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("offline_grid_cache_sizing_card").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_cache_capacity_gauge").assertIsDisplayed()
            val slider = composeRule.onNodeWithTag("offline_grid_cache_budget_slider")
            val _ = slider.assertIsDisplayed()

            val targetPos = 0.65f
            val expectedMb = sliderPositionToMb(targetPos)
            val _ = slider.performSemanticsAction(SemanticsActions.SetProgress) { action ->
                val _ = action(targetPos)
            }
            composeRule.waitForIdle()

            // Verify SharedCacheBudgetSlider commits through ViewerHost.setCacheTotalLimitMb
            // when the user finishes adjusting (SetProgress updates sliderMb and commits).
            assertEquals(expectedMb, host.cacheTotalLimitMb.value)
        } finally {
            host.setCacheTotalLimitMb(originalLimitMb)
            host.subViews.reset()
        }
    }

    @Test
    fun cacheTabGaugePlotsAllGridsBytesUsedAgainstGlobalLimit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalLimitMb = host.cacheTotalLimitMb.value
        val originalOverview = host.cacheOverview.value
        val mib = AssetCacheManager.BYTES_PER_MIB
        val activeOnlyBytes = 16L * mib
        val allGridsBytes = 512L * mib

        host.setCacheTotalLimitMb(1024)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, "cache")

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OfflineGridScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.lastCacheOverviewRefreshJob?.isCompleted == true
            }
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(
                    CacheOverview(
                        totalBytesUsed = activeOnlyBytes,
                        totalLimitBytes = 1024L * mib,
                        freeDiskBytes = 4L * AssetCacheManager.BYTES_PER_GIB,
                        externalLocation = false,
                        rootPath = "/tmp/test-cache",
                        buckets = emptyList(),
                        activeGridKey = "local",
                        allGridsBytesUsed = allGridsBytes,
                        cachedGridCount = 2,
                        gridEntries = listOf(
                            GridCacheSummary(gridKey = "local", bytesUsed = activeOnlyBytes, isActive = true),
                            GridCacheSummary(gridKey = "agni", bytesUsed = allGridsBytes - activeOnlyBytes, isActive = false),
                        ),
                        activeGridBytesUsed = activeOnlyBytes,
                    ),
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("offline_grid_cache_capacity_gauge")
                .assertIsDisplayed()
                .assert(
                    SemanticsMatcher.expectValue(
                        SemanticsProperties.ProgressBarRangeInfo,
                        ProgressBarRangeInfo(current = 0.5f, range = 0f..1f, steps = 24),
                    ),
                )
            val _ = composeRule.onNodeWithText("50%").assertIsDisplayed()
        } finally {
            host.setCacheTotalLimitMb(originalLimitMb)
            host.setCacheOverviewForTest(originalOverview)
            host.subViews.reset()
        }
    }

    @Test
    fun heroCardDisplaysActiveResidentNameWhenAccountsExist() {
        val account = LocalGridAccountInfo(
            id = UUID.randomUUID(),
            rootFolderId = UUID.randomUUID(),
            firstName = "Ada",
            lastName = "Lovelace",
            passwordHash = "hashed",
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridServerHeroCard(
                        localStatus = LocalGridStatus.Hosting("http://127.0.0.1:9000/login", false, null),
                        localAccounts = listOf(account),
                        onOpenAccountSetup = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Active resident: Ada Lovelace").assertIsDisplayed()
    }

    @Test
    fun oarPreviewCardRendersAcrossCyberpunkMetroAndPolishedPacks() {
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var observedCardStyle: CardStyle? = null
        val preview = OfflineGridOarPreview(
            fileName = "neon-plaza.oar",
            regionName = "Neon Plaza",
            gridX = 1000,
            gridY = 1000,
            primCount = 64,
            assetEntryCount = 12,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                    observedCardStyle = LocalLinkpointLayout.current.look.card
                    OfflineGridOarPreviewCard(preview = preview)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_grid_oar_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_grid_oar_preview_filename").assertIsDisplayed()
        assertEquals(CardStyle.CHAMFER, observedCardStyle)

        composeRule.runOnUiThread { layoutPack = LayoutPacks.METRO }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_grid_oar_preview_card").assertIsDisplayed()
        assertEquals(CardStyle.FLAT, observedCardStyle)

        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_grid_oar_preview_card").assertIsDisplayed()
        assertTrue(observedCardStyle != CardStyle.CHAMFER && observedCardStyle != CardStyle.FLAT)
    }

    @Test
    fun oarPreviewBorderResolverUsesThemeTokensAcrossPacksAndContrastModes() {
        val packs = listOf(
            LayoutPacks.TERMINAL,
            LayoutPacks.PIP_BOY,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.METRO,
            LayoutPacks.POLISHED,
        )
        val palette = Palettes.byKey("vaporwave")

        for (highContrast in listOf(false, true)) {
            val expectedMinContrast = if (highContrast) {
                ColorContrast.WCAG_HIGH_CONTRAST_CHROME
            } else {
                ColorContrast.WCAG_AA_CHROME
            }
            for (pack in packs) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val spec = resolveOfflineGridOarPreviewBorderSpec(
                    look = look,
                    layout = pack,
                    colorScheme = cs,
                )

                assertEquals(
                    "${pack.key} (hc=$highContrast) strokeWidth should match controlBorderWidth",
                    look.controlBorderWidth,
                    spec.strokeWidth,
                )
                assertEquals(
                    "${pack.key} (hc=$highContrast) cornerRadius should match layout.cornerMedium",
                    pack.cornerMedium,
                    spec.cornerRadius,
                )
                assertEquals(
                    "${pack.key} (hc=$highContrast) chamfered should match CardStyle.CHAMFER",
                    pack.look.card == CardStyle.CHAMFER,
                    spec.chamfered,
                )

                val contrast = ColorContrast.compositedContrastRatio(
                    spec.color,
                    look.panelSurface.copy(alpha = 1f),
                )
                assertTrue(
                    "${pack.key} (hc=$highContrast) border contrast $contrast < ${look.chromeFloor}",
                    contrast >= look.chromeFloor && contrast >= expectedMinContrast,
                )

                when (pack) {
                    LayoutPacks.TERMINAL -> {
                        val expectedWidth = if (highContrast) 2.dp else 1.dp
                        assertEquals(expectedWidth, spec.strokeWidth)
                        assertEquals(4.dp, spec.cornerRadius)
                        assertFalse("TERMINAL should use solid wireframe border", spec.dashed)
                        assertEquals(
                            resolveTerminalCrtBorderColor(
                                accentColor = cs.primary,
                                panelSurface = look.panelSurface,
                                chromeFloor = look.chromeFloor,
                            ),
                            spec.color,
                        )
                    }

                    LayoutPacks.PIP_BOY -> {
                        assertFalse("PIP_BOY (TERMINAL_CRT) should use solid wireframe border", spec.dashed)
                        assertTrue(
                            "PIP_BOY border width should be >= ${if (highContrast) 2.dp else 1.dp}",
                            spec.strokeWidth >= if (highContrast) 2.dp else 1.dp,
                        )
                        assertEquals(
                            resolveTerminalCrtBorderColor(
                                accentColor = cs.primary,
                                panelSurface = look.panelSurface,
                                chromeFloor = look.chromeFloor,
                            ),
                            spec.color,
                        )
                    }

                    LayoutPacks.CYBERPUNK -> {
                        assertTrue("CYBERPUNK should preserve chamfered geometry", spec.chamfered)
                        assertEquals(!highContrast, spec.dashed)
                        if (highContrast) {
                            assertTrue("CYBERPUNK HC border must be >= 2.dp", spec.strokeWidth >= 2.dp)
                        }
                    }

                    LayoutPacks.METRO -> {
                        assertNull("METRO uses CardStyle.FLAT with null cardBorder", look.cardBorder)
                        assertEquals(!highContrast, spec.dashed)
                        assertTrue(
                            "METRO border width must respect controlBorderWidth floor",
                            spec.strokeWidth >= if (highContrast) 2.dp else 1.dp,
                        )
                    }

                    LayoutPacks.POLISHED -> {
                        assertEquals(!highContrast, spec.dashed)
                        assertTrue(
                            "POLISHED border width must respect controlBorderWidth floor",
                            spec.strokeWidth >= if (highContrast) 2.dp else 1.dp,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun oarPreviewCardRendersInTerminalStandardAndHighContrastModes() {
        var highContrast by mutableStateOf(false)
        var observedSpec: OfflineGridOarPreviewBorderSpec? = null
        val preview = OfflineGridOarPreview(
            fileName = "crt-sandbox.oar",
            regionName = "CRT Sandbox",
            gridX = 1000,
            gridY = 1000,
            primCount = 42,
            assetEntryCount = 9,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("vaporwave"),
                    layout = LayoutPacks.TERMINAL,
                    highContrastOverride = highContrast,
                ) {
                    observedSpec = resolveOfflineGridOarPreviewBorderSpec(
                        look = LocalLinkpointLook.current,
                        layout = LocalLinkpointLayout.current,
                        colorScheme = MaterialTheme.colorScheme,
                    )
                    OfflineGridOarPreviewCard(preview = preview)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_grid_oar_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_grid_oar_preview_filename")
            .assertIsDisplayed()
            .assertTextContains("crt-sandbox.oar", substring = true)
        assertEquals(1.dp, observedSpec?.strokeWidth)
        assertEquals(false, observedSpec?.dashed)

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_grid_oar_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_grid_oar_preview_filename")
            .assertIsDisplayed()
            .assertTextContains("crt-sandbox.oar", substring = true)
        assertEquals(2.dp, observedSpec?.strokeWidth)
        assertEquals(false, observedSpec?.dashed)
    }

    @Test
    fun heroCardActionStackBreakpointMatches300dpThreshold() {
        assertTrue(shouldStackOfflineGridHeroActions(268.dp))
        assertTrue(shouldStackOfflineGridHeroActions(299.dp))
        assertFalse(shouldStackOfflineGridHeroActions(300.dp))
        assertFalse(shouldStackOfflineGridHeroActions(308.dp))
    }

    @Test
    fun heroCardStacksActionButtonsAt320dpWithoutMidWordWrap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp).padding(horizontal = 12.dp)) {
                        OfflineGridServerHeroCard(
                            localStatus = LocalGridStatus.Stopped,
                            localAccounts = emptyList(),
                            onOpenAccountSetup = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val toggleBounds = composeRule.onNodeWithTag("offline_grid_hero_toggle_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val accountBounds = composeRule.onNodeWithTag("offline_grid_hero_account_setup_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected ACCOUNT SETUP button stacked below START GRID at 320dp " +
                "(toggle=$toggleBounds, account=$accountBounds)",
            accountBounds.top >= toggleBounds.bottom - 1.dp,
        )

        val accountLabel = app.getString(R.string.offline_grid_account_setup_btn)
        val labelNode = composeRule.onNodeWithText(accountLabel, useUnmergedTree = true)
        val results = mutableListOf<TextLayoutResult>()
        val action = labelNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue("Expected GetTextLayoutResult action on ACCOUNT SETUP label", action?.invoke(results) == true)
        for (layout in results) {
            assertNull(
                "Expected no mid-word wrap in '$accountLabel' at 320dp",
                LayoutInvariantChecker.findMidWordWrapToken(layout),
            )
        }
    }

    @Test
    fun heroCardKeepsActionButtonsSideBySideAt360dp() {
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(360.dp).padding(horizontal = 12.dp)) {
                        OfflineGridServerHeroCard(
                            localStatus = LocalGridStatus.Stopped,
                            localAccounts = emptyList(),
                            onOpenAccountSetup = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val toggleBounds = composeRule.onNodeWithTag("offline_grid_hero_toggle_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val accountBounds = composeRule.onNodeWithTag("offline_grid_hero_account_setup_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected hero action buttons side by side at 360dp " +
                "(toggle=$toggleBounds, account=$accountBounds)",
            accountBounds.left >= toggleBounds.right - 1.dp &&
                toggleBounds.top < accountBounds.bottom &&
                accountBounds.top < toggleBounds.bottom,
        )
    }

    @Test
    fun pfsPanelShowsLoadingIndicatorWhileRecoveringAndDismissesRecoveryBanner() {
        val gate = CompletableDeferred<StudioProjectRecoveryResult>()
        val recoveredPrim = LocalScenePrim(11L, "Recovered Arch", 128f, 128f, 25f, 1f, 1f, 1f)
        var inspectedCount = 0
        var updatedPrims: List<LocalScenePrim> = emptyList()

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridPfsProjectPanel(
                        onScenePrimsUpdated = { updatedPrims = it },
                        onInspectProjectRecovery = { _, _ ->
                            inspectedCount++
                            if (inspectedCount == 1) {
                                StudioProjectRecoveryStatus(
                                    hasProjectFile = false,
                                    hasBackupFile = true,
                                    hasUncommittedTempFile = false,
                                    journalEntryCount = 1,
                                )
                            } else {
                                StudioProjectRecoveryStatus(
                                    hasProjectFile = true,
                                    hasBackupFile = true,
                                    hasUncommittedTempFile = false,
                                    journalEntryCount = 0,
                                )
                            }
                        },
                        onRecoverProject = { _, _ -> gate.await() },
                    )
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "offline_grid_pfs_recovery_banner"),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("offline_grid_pfs_recovery_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_grid_pfs_loading").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("offline_grid_pfs_recover_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "offline_grid_pfs_loading"),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("offline_grid_pfs_loading").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_recover_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_open_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_save_button").assertIsNotEnabled()

        val _ = gate.complete(
            StudioProjectRecoveryResult(
                project = PrimforgeProject(
                    manifest = PfsManifest(projectName = "Recovered Studio"),
                    regionName = LocalGridServer.REGION_NAME,
                    prims = listOf(recoveredPrim),
                ),
                missingAssetIds = emptySet(),
                appliedMigrations = emptyList(),
                replayedJournalEntries = emptyList(),
                discardedTempFile = false,
                recoveredFromBackup = true,
                discardedCorruptJournalLines = 0,
            ),
        )
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "offline_grid_pfs_notice"),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("offline_grid_pfs_loading").assertDoesNotExist()
        composeRule.onNodeWithTag("offline_grid_pfs_recovery_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_open_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_save_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_notice")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        assertEquals(listOf(recoveredPrim), updatedPrims)
    }

    @Test
    fun pfsPanelShowsErrorNoticeResetsBusyStateAndKeepsRecoveryBannerOnFailure() {
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridPfsProjectPanel(
                        onScenePrimsUpdated = {},
                        onInspectProjectRecovery = { _, _ ->
                            StudioProjectRecoveryStatus(
                                hasProjectFile = false,
                                hasBackupFile = true,
                                hasUncommittedTempFile = false,
                                journalEntryCount = 2,
                            )
                        },
                        onRecoverProject = { _, _ ->
                            throw IllegalStateException("Disk full while committing recovery snapshot")
                        },
                    )
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "offline_grid_pfs_recovery_banner"),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("offline_grid_pfs_recover_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "offline_grid_pfs_notice"),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("offline_grid_pfs_loading").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_recovery_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_recover_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_open_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_save_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_notice")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
            .assertTextContains("Disk full while committing recovery snapshot", substring = true)
    }

    @Test
    fun pfsPanelHandlesPostRecoveryInspectionFailureWithoutCrashingOrStrandingBusyState() {
        var inspectCalls = 0
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridPfsProjectPanel(
                        onScenePrimsUpdated = {},
                        onInspectProjectRecovery = { _, _ ->
                            inspectCalls++
                            if (inspectCalls == 1) {
                                StudioProjectRecoveryStatus(
                                    hasProjectFile = false,
                                    hasBackupFile = true,
                                    hasUncommittedTempFile = false,
                                    journalEntryCount = 1,
                                )
                            } else {
                                throw IllegalStateException("I/O error inspecting recovery dir")
                            }
                        },
                        onRecoverProject = { _, _ ->
                            StudioProjectRecoveryResult(
                                project = PrimforgeProject(
                                    manifest = PfsManifest(projectName = "Fallback Status Test"),
                                    regionName = LocalGridServer.REGION_NAME,
                                    prims = emptyList(),
                                ),
                                missingAssetIds = emptySet(),
                                appliedMigrations = emptyList(),
                                replayedJournalEntries = emptyList(),
                                discardedTempFile = false,
                                recoveredFromBackup = true,
                                discardedCorruptJournalLines = 0,
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "offline_grid_pfs_recovery_banner"),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("offline_grid_pfs_recover_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "offline_grid_pfs_notice"),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("offline_grid_pfs_loading").assertDoesNotExist()
        // Falls back to prior recoveryStatus when post-recovery inspectProjectRecovery throws.
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_recovery_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_recover_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_pfs_notice")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun pfsPanelEndToEndRecoveryClearsDiskArtifactsAndDismissesBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val projectDir = LocalGridRuntime.studioProjectDir(app.filesDir)
        val _ = projectDir.deleteRecursively()
        val prim = LocalScenePrim(77L, "Disk Prim", 128f, 128f, 25f, 1f, 1f, 1f)
        val store = LocalGridRuntime.studioProjectStore(app.filesDir)
        var updatedPrims: List<LocalScenePrim> = emptyList()

        try {
            val project = PrimforgeProject(
                manifest = PfsManifest(projectName = "Disk Recovery"),
                regionName = LocalGridServer.REGION_NAME,
                prims = listOf(prim),
            )
            val _ = store.saveAtomic(project, clearJournal = true)
            store.appendJournalEntry(
                StudioJournalEntry(
                    sequence = 1L,
                    localId = prim.localId,
                    editKind = "move",
                    beforeJson = "",
                    afterJson = "",
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OfflineGridPfsProjectPanel(
                            onScenePrimsUpdated = { updatedPrims = it },
                        )
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "offline_grid_pfs_recovery_banner"),
                ).fetchSemanticsNodes().isNotEmpty()
            }

            val _ = composeRule.onNodeWithTag("offline_grid_pfs_recover_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "offline_grid_pfs_notice"),
                ).fetchSemanticsNodes().isNotEmpty()
            }

            composeRule.onNodeWithTag("offline_grid_pfs_recovery_banner").assertDoesNotExist()
            composeRule.onNodeWithTag("offline_grid_pfs_loading").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("offline_grid_pfs_notice")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            assertEquals(listOf(prim), updatedPrims)
            assertFalse(LocalGridRuntime.inspectProjectRecovery(app.filesDir).hasRecoveryData)
        } finally {
            val _ = projectDir.deleteRecursively()
        }
    }
}
