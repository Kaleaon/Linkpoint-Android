package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.BucketStats
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.CacheOverview
import app.linkpoint.core.cache.GridCacheSummary
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.CacheOperationState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class OfflineGridCacheComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleOverview(externalLocation: Boolean = false): CacheOverview = CacheOverview(
        totalBytesUsed = 4_096L,
        totalLimitBytes = 64L * 1024L * 1024L,
        freeDiskBytes = 1024L * 1024L * 1024L,
        externalLocation = externalLocation,
        rootPath = "/tmp/test-cache",
        buckets = listOf(
            BucketStats(
                bucket = CacheBucket.TEXTURES,
                bytesUsed = 4_096L,
                limitBytes = 32L * 1024L * 1024L,
                entryCount = 2,
                hits = 1L,
                misses = 0L,
                enabled = true,
            ),
            BucketStats(
                bucket = CacheBucket.SOUNDS,
                bytesUsed = 0L,
                limitBytes = 16L * 1024L * 1024L,
                entryCount = 0,
                hits = 0L,
                misses = 0L,
                enabled = true,
            ),
        ),
        activeGridKey = "agni",
        allGridsBytesUsed = 8_192L,
        cachedGridCount = 2,
        gridEntries = listOf(
            GridCacheSummary(gridKey = "agni", bytesUsed = 4_096L, isActive = true),
            GridCacheSummary(gridKey = "osgrid", bytesUsed = 4_096L, isActive = false),
        ),
        activeGridBytesUsed = 4_096L,
    )

    @Test
    fun offlineGridCacheDisablesClearButtonsWhileRunningAndRendersStatusBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        host.caches.textures.put("offline-grid-busy-test", ByteArray(4_096) { 0x5A })
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, "cache")
        host.cacheOverview.value = sampleOverview()
        host.cacheOperationCoordinator.setStateForTest(
            CacheOperationState.Running("Clearing Textures cache..."),
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OfflineGridScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.cacheOverview.value = sampleOverview()
            }
            composeRule.waitForIdle()

            val banner = composeRule.onNodeWithTag("settings_cache_operation_banner")
            val _ = banner.assertIsDisplayed()
            val _ = banner.assert(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
            )
            val _ = composeRule.onNodeWithTag("settings_cache_operation_loader", useUnmergedTree = true).assertExists()

            val textureBucketBtn = composeRule.onNodeWithTag("offline_grid_clear_bucket_${CacheBucket.TEXTURES.dirName}")
            val _ = textureBucketBtn.performScrollTo()
            val _ = textureBucketBtn.assertIsNotEnabled()

            val emptyBucketBtn = composeRule.onNodeWithTag("offline_grid_clear_bucket_${CacheBucket.SOUNDS.dirName}")
            val _ = emptyBucketBtn.performScrollTo()
            val _ = emptyBucketBtn.assertIsNotEnabled()

            val clearCurrentBtn = composeRule.onNodeWithTag("offline_grid_clear_current_grid_button")
            val _ = clearCurrentBtn.performScrollTo()
            val _ = clearCurrentBtn.assertIsNotEnabled()

            val clearAllGridsBtn = composeRule.onNodeWithTag("offline_grid_clear_all_grids_button")
            val _ = clearAllGridsBtn.performScrollTo()
            val _ = clearAllGridsBtn.assertIsNotEnabled()

            val perGridBtn = composeRule.onNodeWithTag("offline_grid_clear_grid_agni")
            val _ = perGridBtn.performScrollTo()
            val _ = perGridBtn.assertIsNotEnabled()

            // Transition to Succeeded -> buttons with eligible data re-enable, empty bucket stays disabled, banner stays polite.
            composeRule.runOnUiThread {
                host.cacheOverview.value = sampleOverview()
                host.cacheOperationCoordinator.setStateForTest(
                    CacheOperationState.Succeeded("Cleared Textures cache."),
                )
            }
            composeRule.waitForIdle()

            val _ = textureBucketBtn.performScrollTo()
            val _ = textureBucketBtn.assertIsEnabled()
            val _ = emptyBucketBtn.performScrollTo()
            val _ = emptyBucketBtn.assertIsNotEnabled()
            val _ = clearCurrentBtn.performScrollTo()
            val _ = clearCurrentBtn.assertIsEnabled()
            val _ = clearAllGridsBtn.performScrollTo()
            val _ = clearAllGridsBtn.assertIsEnabled()
            val _ = perGridBtn.performScrollTo()
            val _ = perGridBtn.assertIsEnabled()

            val _ = banner.performScrollTo()
            val _ = banner.assertIsDisplayed()
            val _ = banner.assert(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
            )

            // Transition to Failed -> banner uses Assertive live region and buttons stay enabled.
            composeRule.runOnUiThread {
                host.cacheOperationCoordinator.setStateForTest(
                    CacheOperationState.Failed("Failed to delete cached files."),
                )
            }
            composeRule.waitForIdle()

            val _ = banner.performScrollTo()
            val _ = banner.assertIsDisplayed()
            val _ = banner.assert(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive),
            )
            val _ = clearCurrentBtn.performScrollTo()
            val _ = clearCurrentBtn.assertIsEnabled()
            val _ = clearAllGridsBtn.performScrollTo()
            val _ = clearAllGridsBtn.assertIsEnabled()
        } finally {
            host.caches.clearBucket(CacheBucket.TEXTURES)
            host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)
            host.cacheOverview.value = originalOverview
            host.subViews.reset()
        }
    }

    @Test
    fun bucketAndClearAllButtonsRequireConfirmationBeforeClearing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        host.caches.textures.put("offline-grid-confirm-test", ByteArray(4_096) { 0x3C })
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, "cache")
        host.setCacheOverviewForTest(host.caches.overview())
        host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OfflineGridScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()
            // Entering the cache subview launches an async overview refresh that
            // overwrites the seeded overview with a real snapshot; let it settle,
            // then pin the sample overview so bucket enablement is deterministic
            // regardless of leftover on-disk cache contents.
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.lastCacheOverviewRefreshJob?.isCompleted == true
            }
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(sampleOverview())
                host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)
            }
            composeRule.waitForIdle()

            // Tapping bucket clear opens ConfirmDestructiveDialog without showing a premature notice.
            val textureBucketBtn = composeRule.onNodeWithTag("offline_grid_clear_bucket_${CacheBucket.TEXTURES.dirName}")
            val _ = textureBucketBtn.performScrollTo()
            val _ = textureBucketBtn.assertIsEnabled()
            val _ = textureBucketBtn.performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("offline_grid_clear_bucket_confirm").assertIsDisplayed()
            composeRule.onNodeWithTag("settings_cache_operation_banner").assertDoesNotExist()
            composeRule.onNodeWithText("Cleared ${CacheBucket.TEXTURES.label} cache.").assertDoesNotExist()

            // Dismissing closes the dialog without invoking clearCacheBucket.
            val _ = composeRule.onNodeWithTag("offline_grid_clear_bucket_dismiss").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("offline_grid_clear_bucket_confirm").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_operation_banner").assertDoesNotExist()

            // Re-open and confirm -> invokes clearCacheBucket via CacheOperationCoordinator.
            val _ = textureBucketBtn.performScrollTo()
            val _ = textureBucketBtn.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_bucket_confirm").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                ShadowLooper.idleMainLooper()
                host.cacheOperationState.value is CacheOperationState.Succeeded ||
                    host.cacheOperationState.value is CacheOperationState.Failed
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_cache_operation_banner").performScrollTo().assertIsDisplayed()

            // Reset to Idle and restore sample overview so purge action buttons are rendered.
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(sampleOverview())
                host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)
            }
            composeRule.waitForIdle()

            // Tapping clear-current-grid opens SharedClearCurrentGridDialog without immediate clearing.
            val clearCurrentBtn = composeRule.onNodeWithTag("offline_grid_clear_current_grid_button")
            val _ = clearCurrentBtn.performScrollTo()
            val _ = clearCurrentBtn.assertIsEnabled()
            val _ = clearCurrentBtn.performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_confirm").assertIsDisplayed()
            composeRule.onNodeWithTag("settings_cache_operation_banner").assertDoesNotExist()
            composeRule.onNodeWithText("Cleared all active grid caches.").assertDoesNotExist()

            // Dismissing cancels clear-current-grid.
            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_dismiss").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("offline_grid_clear_current_grid_confirm").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_operation_banner").assertDoesNotExist()

            // Re-open and confirm -> invokes clearAllCaches via CacheOperationCoordinator.
            val _ = clearCurrentBtn.performScrollTo()
            val _ = clearCurrentBtn.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_confirm").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                ShadowLooper.idleMainLooper()
                host.cacheOperationState.value is CacheOperationState.Succeeded ||
                    host.cacheOperationState.value is CacheOperationState.Failed
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_cache_operation_banner").performScrollTo().assertIsDisplayed()

            // Reset to Idle and verify Clear All Grids requires confirmation before invoking clearAllGridCaches.
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(sampleOverview())
                host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)
            }
            composeRule.waitForIdle()

            val clearAllGridsBtn = composeRule.onNodeWithTag("offline_grid_clear_all_grids_button")
            val _ = clearAllGridsBtn.performScrollTo()
            val _ = clearAllGridsBtn.assertIsEnabled()
            val _ = clearAllGridsBtn.performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("offline_grid_clear_all_grids_confirm").assertIsDisplayed()
            composeRule.onNodeWithTag("settings_cache_operation_banner").assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("offline_grid_clear_all_grids_dismiss").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("offline_grid_clear_all_grids_confirm").assertDoesNotExist()

            val _ = clearAllGridsBtn.performScrollTo()
            val _ = clearAllGridsBtn.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_all_grids_confirm").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                ShadowLooper.idleMainLooper()
                host.cacheOperationState.value is CacheOperationState.Succeeded ||
                    host.cacheOperationState.value is CacheOperationState.Failed
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_cache_operation_banner").performScrollTo().assertIsDisplayed()
        } finally {
            host.caches.clearBucket(CacheBucket.TEXTURES)
            host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)
            host.setCacheOverviewForTest(originalOverview)
            host.subViews.reset()
        }
    }

    @Test
    fun storageLocationLabelReflectsCacheOverviewExternalLocationNotPrefs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        assertTrue("Robolectric test app must expose externalCacheDir", host.hasExternalCacheDir)
        val originalOverview = host.cacheOverview.value
        val originalPref = host.prefs.cacheLocationExternal
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, "cache")
        // Deliberately diverge prefs from cacheOverview to prove UI binds to cacheOverview.externalLocation.
        host.prefs.cacheLocationExternal = true
        host.cacheOverview.value = sampleOverview(externalLocation = false)

        val internalText = app.getString(
            R.string.dest_offline_grid_cache_location,
            app.getString(R.string.dest_offline_grid_cache_internal),
        )
        val externalText = app.getString(
            R.string.dest_offline_grid_cache_location,
            app.getString(R.string.dest_offline_grid_cache_external),
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OfflineGridScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText(internalText).performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText(externalText).assertDoesNotExist()

            // Flip cacheOverview.externalLocation to true while prefs is false -> label updates to External.
            composeRule.runOnUiThread {
                host.prefs.cacheLocationExternal = false
                host.cacheOverview.value = sampleOverview(externalLocation = true)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText(externalText).performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText(internalText).assertDoesNotExist()
        } finally {
            host.prefs.cacheLocationExternal = originalPref
            host.cacheOverview.value = originalOverview
            host.subViews.reset()
        }
    }

    @Test
    fun offlineGridCacheReportsMultiGridGaugeAndSeparatesReclaimableFromPreservedData() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val originalLimitMb = host.cacheTotalLimitMb.value
        val mib = AssetCacheManager.BYTES_PER_MIB

        val localReclaimable = 5L * mib
        val localPreserved = 3L * mib
        val agniReclaimable = 40L * mib
        val agniPreserved = 12L * mib
        val osgridReclaimable = 10L * mib
        val allGridsTotal = localReclaimable + localPreserved + agniReclaimable + agniPreserved + osgridReclaimable
        val sharedExternal = 30L * mib
        val enforcedGlobalTotal = allGridsTotal + sharedExternal
        val clearAllReclaimable = localReclaimable + agniReclaimable + osgridReclaimable + 10L * mib

        val multiGridOverview = CacheOverview(
            totalBytesUsed = localReclaimable + localPreserved,
            totalLimitBytes = 256L * mib,
            freeDiskBytes = 4L * AssetCacheManager.BYTES_PER_GIB,
            externalLocation = false,
            rootPath = "/tmp/test-cache",
            buckets = listOf(
                BucketStats(
                    bucket = CacheBucket.TEXTURES,
                    bytesUsed = localReclaimable,
                    limitBytes = 128L * mib,
                    entryCount = 4,
                    hits = 2L,
                    misses = 1L,
                    enabled = true,
                ),
            ),
            activeGridKey = "local",
            allGridsBytesUsed = allGridsTotal,
            cachedGridCount = 3,
            gridEntries = listOf(
                GridCacheSummary(
                    gridKey = "local",
                    bytesUsed = localReclaimable + localPreserved,
                    isActive = true,
                    reclaimableBytes = localReclaimable,
                    preservedBytes = localPreserved,
                ),
                GridCacheSummary(
                    gridKey = "agni",
                    bytesUsed = agniReclaimable + agniPreserved,
                    isActive = false,
                    reclaimableBytes = agniReclaimable,
                    preservedBytes = agniPreserved,
                ),
                GridCacheSummary(
                    gridKey = "osgrid",
                    bytesUsed = osgridReclaimable,
                    isActive = false,
                    reclaimableBytes = osgridReclaimable,
                    preservedBytes = 0L,
                ),
            ),
            activeGridBytesUsed = localReclaimable + localPreserved,
            sharedExternalBytesUsed = sharedExternal,
            activeGridReclaimableBytes = localReclaimable,
            clearAllReclaimableBytes = clearAllReclaimable,
        )

        host.setCacheTotalLimitMb(256)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, "cache")
        host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)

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
                host.setCacheOverviewForTest(multiGridOverview)
            }
            composeRule.waitForIdle()

            // Capacity gauge plots enforcedGlobalBytesUsed (70 MB grids + 30 MB shared = 100.0 MB)
            // against global 256 MB budget (~39%), not active-grid (8.0 MB / 3%) or grids-only (70.0 MB / 27%).
            val expectedGaugeSummary = app.getString(
                R.string.offline_grid_cache_gauge_summary,
                AssetCacheManager.formatBytes(enforcedGlobalTotal),
                AssetCacheManager.formatMbBudget(256),
            )
            val _ = composeRule.onNodeWithText(expectedGaugeSummary).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("39%").assertIsDisplayed()

            // Per-grid rows show reclaimableBytes separately from preservedBytes.
            val _ = composeRule.onNodeWithTag("offline_grid_cached_grid_row_local").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_cached_grid_active_badge_local").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_cached_grid_size_local")
                .assertTextContains("5.0 MB")
            val _ = composeRule.onNodeWithTag("offline_grid_cached_grid_preserved_local")
                .assertTextContains("3.0 MB preserved", substring = true)

            val _ = composeRule.onNodeWithTag("offline_grid_cached_grid_row_agni").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_cached_grid_size_agni")
                .assertTextContains("40.0 MB")
            val _ = composeRule.onNodeWithTag("offline_grid_cached_grid_preserved_agni")
                .assertTextContains("12.0 MB preserved", substring = true)

            val _ = composeRule.onNodeWithTag("offline_grid_cached_grid_row_osgrid").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_cached_grid_size_osgrid")
                .assertTextContains("10.0 MB")
            composeRule.onNodeWithTag("offline_grid_cached_grid_preserved_osgrid").assertDoesNotExist()

            // Per-grid clear dialog for agni matches reclaimableBytes (40.0 MB), not combined 52.0 MB.
            val _ = composeRule.onNodeWithTag("offline_grid_clear_grid_agni").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("(40.0 MB)", substring = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_grid_dismiss").performClick()
            composeRule.waitForIdle()

            // Current-grid clear dialog reports activeGridReclaimableBytes (5.0 MB).
            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("(5.0 MB)", substring = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_dismiss").performClick()
            composeRule.waitForIdle()

            // All-grids clear dialog reports clearAllReclaimableBytes (65.0 MB total).
            val _ = composeRule.onNodeWithTag("offline_grid_clear_all_grids_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("65.0 MB total", substring = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_all_grids_dismiss").performClick()
            composeRule.waitForIdle()
        } finally {
            host.setCacheTotalLimitMb(originalLimitMb)
            host.setCacheOverviewForTest(originalOverview)
            host.subViews.reset()
        }
    }

    @Test
    fun connectedSessionClearDialogsShowLiveSessionWarningAndTwoConfirmActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val stateField = host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val sessionStateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
        val originalSessionState = sessionStateFlow.value

        sessionStateFlow.value = ConnectionState.CONNECTED
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, "cache")
        host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)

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
                host.setCacheOverviewForTest(sampleOverview())
                host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)
            }
            composeRule.waitForIdle()

            // Current-grid dialog while connected shows live-session notice, Clear & Relog Now, Clear Only, and Cancel.
            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_cache_live_session_notice").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_confirm_and_relog").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_confirm").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_dismiss").assertIsDisplayed()
            val _ = composeRule.onNodeWithText(app.getString(R.string.settings_cache_clear_and_relog_now)).assertIsDisplayed()
            val _ = composeRule.onNodeWithText(app.getString(R.string.settings_cache_clear_only)).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_dismiss").performClick()
            composeRule.waitForIdle()

            // All-grids dialog while connected shows live-session notice and two confirm actions.
            val _ = composeRule.onNodeWithTag("offline_grid_clear_all_grids_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_cache_live_session_notice").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_all_grids_confirm_and_relog").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_all_grids_confirm").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_all_grids_dismiss").performClick()
            composeRule.waitForIdle()

            // Active per-grid dialog (agni) while connected shows live-session notice and two confirm actions.
            val _ = composeRule.onNodeWithTag("offline_grid_clear_grid_agni").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_cache_live_session_notice").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_grid_confirm_and_relog").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_grid_confirm").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_grid_dismiss").performClick()
            composeRule.waitForIdle()

            // Inactive per-grid dialog (osgrid) stays single-action even while connected.
            val _ = composeRule.onNodeWithTag("offline_grid_clear_grid_osgrid").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("settings_cache_live_session_notice").assertDoesNotExist()
            composeRule.onNodeWithTag("offline_grid_clear_grid_confirm_and_relog").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_grid_confirm").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_grid_dismiss").performClick()
            composeRule.waitForIdle()
        } finally {
            sessionStateFlow.value = originalSessionState
            host.setCacheOverviewForTest(originalOverview)
            host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)
            host.subViews.reset()
        }
    }

    @Test
    fun disconnectedSessionClearDialogsShowSingleActionWithoutLiveSessionWarning() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val stateField = host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val sessionStateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
        val originalSessionState = sessionStateFlow.value

        sessionStateFlow.value = ConnectionState.DISCONNECTED
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, "cache")
        host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)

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
                host.setCacheOverviewForTest(sampleOverview())
                host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)
            }
            composeRule.waitForIdle()

            // Disconnected current-grid dialog uses single-action ConfirmDestructiveDialog.
            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("settings_cache_live_session_notice").assertDoesNotExist()
            composeRule.onNodeWithTag("offline_grid_clear_current_grid_confirm_and_relog").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_confirm").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_current_grid_dismiss").performClick()
            composeRule.waitForIdle()

            // Disconnected all-grids dialog uses single-action ConfirmDestructiveDialog.
            val _ = composeRule.onNodeWithTag("offline_grid_clear_all_grids_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("settings_cache_live_session_notice").assertDoesNotExist()
            composeRule.onNodeWithTag("offline_grid_clear_all_grids_confirm_and_relog").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_all_grids_confirm").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_all_grids_dismiss").performClick()
            composeRule.waitForIdle()
        } finally {
            sessionStateFlow.value = originalSessionState
            host.setCacheOverviewForTest(originalOverview)
            host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)
            host.subViews.reset()
        }
    }

    @Test
    fun offlineGridCacheDisablesPerGridClearWhenReclaimableBytesAreZeroAndKeepsPreservedOnlyRowVisible() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val mib = AssetCacheManager.BYTES_PER_MIB

        val overview = CacheOverview(
            totalBytesUsed = 0L,
            totalLimitBytes = 256L * mib,
            freeDiskBytes = 4L * AssetCacheManager.BYTES_PER_GIB,
            externalLocation = false,
            rootPath = "/tmp/test-cache",
            buckets = emptyList(),
            activeGridKey = "local",
            allGridsBytesUsed = 9L * mib,
            cachedGridCount = 2,
            gridEntries = listOf(
                GridCacheSummary(
                    gridKey = "local",
                    bytesUsed = 0L,
                    isActive = true,
                    reclaimableBytes = 0L,
                    preservedBytes = 0L,
                ),
                GridCacheSummary(
                    gridKey = "osgrid",
                    bytesUsed = 3L * mib,
                    isActive = false,
                    reclaimableBytes = 0L,
                    preservedBytes = 3L * mib,
                ),
                GridCacheSummary(
                    gridKey = "agni",
                    bytesUsed = 6L * mib,
                    isActive = false,
                    reclaimableBytes = 6L * mib,
                    preservedBytes = 0L,
                ),
            ),
            activeGridBytesUsed = 0L,
            activeGridReclaimableBytes = 0L,
            allGridsReclaimableBytes = 6L * mib,
            allGridsPreservedBytes = 3L * mib,
        )

        host.subViews.select(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, "cache")
        host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)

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
                host.setCacheOverviewForTest(overview)
                host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("offline_grid_clear_grid_local")
                .performScrollTo()
                .assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("offline_grid_cached_grid_preserved_osgrid")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("3.0 MB preserved", substring = true)
            val _ = composeRule.onNodeWithTag("offline_grid_clear_grid_osgrid")
                .performScrollTo()
                .assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("offline_grid_clear_grid_agni")
                .performScrollTo()
                .assertIsEnabled()
        } finally {
            host.setCacheOverviewForTest(originalOverview)
            host.cacheOperationCoordinator.setStateForTest(CacheOperationState.Idle)
            host.subViews.reset()
        }
    }
}
