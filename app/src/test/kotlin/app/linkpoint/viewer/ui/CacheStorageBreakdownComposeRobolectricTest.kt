package app.linkpoint.viewer.ui

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertRangeInfoEquals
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
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CacheStorageBreakdownComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun storageSettingsSeparatesActiveGridCachedGridsAndSharedAppStorage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value

        val agniBytes = 10L * AssetCacheManager.BYTES_PER_MIB
        val osgridBytes = 5L * AssetCacheManager.BYTES_PER_MIB
        val mlKitBytes = 30L * AssetCacheManager.BYTES_PER_MIB
        val sharedWebViewBytes = 2L * AssetCacheManager.BYTES_PER_MIB

        val testOverview = CacheOverview(
            totalBytesUsed = agniBytes,
            totalLimitBytes = 2048L * AssetCacheManager.BYTES_PER_MIB,
            freeDiskBytes = 4L * AssetCacheManager.BYTES_PER_GIB,
            externalLocation = false,
            rootPath = "/tmp/cache/grids/agni",
            buckets = CacheBucket.entries.map { bucket ->
                BucketStats(
                    bucket = bucket,
                    bytesUsed = if (bucket == CacheBucket.TEXTURES) agniBytes else 0L,
                    limitBytes = 256L * AssetCacheManager.BYTES_PER_MIB,
                    entryCount = if (bucket == CacheBucket.TEXTURES) 1 else 0,
                    hits = 0L,
                    misses = 0L,
                    enabled = true,
                )
            },
            activeGridKey = Grid.AGNI.key,
            allGridsBytesUsed = agniBytes + osgridBytes,
            cachedGridCount = 2,
            gridEntries = listOf(
                GridCacheSummary(gridKey = Grid.AGNI.key, bytesUsed = agniBytes, isActive = true),
                GridCacheSummary(gridKey = Grid.OSGRID.key, bytesUsed = osgridBytes, isActive = false),
            ),
            externalContributorBytes = mapOf(
                AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS to mlKitBytes,
                AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES to osgridBytes + sharedWebViewBytes,
            ),
            externalContributorsTotalBytes = mlKitBytes + osgridBytes + sharedWebViewBytes,
            activeGridBytesUsed = agniBytes,
            sharedExternalBytesUsed = mlKitBytes + sharedWebViewBytes,
            sharedExternalContributorBytes = mapOf(
                AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS to mlKitBytes,
                AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES to sharedWebViewBytes,
            ),
        )
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LazyColumn {
                            storageAndCacheSettingsItems(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(testOverview)
            }
            composeRule.waitForIdle()

            // Storage panel subtitle shows enforced global total (47.0 MB) against budget while keeping active grid (10.0 MB) clear.
            val _ = composeRule.onNodeWithText("47.0 MB used of", substring = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("(10.0 MB)", substring = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("(2 grids)", substring = true).assertIsDisplayed()

            // Total budget 24-segment meter and stacked chart both reflect enforced global total (47.0 MB).
            val expectedTotalRatio = (47f / 2048f).coerceIn(0f, 1f)
            val _ = composeRule.onNodeWithTag("settings_cache_total_budget_meter")
                .assertIsDisplayed()
                .assertRangeInfoEquals(ProgressBarRangeInfo(expectedTotalRatio, 0f..1f, 24))
                .assert(
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription),
                )
            val _ = composeRule.onNodeWithTag("settings_cache_stacked_chart")
                .assertIsDisplayed()
                .assertContentDescriptionContains("47.0 MB", substring = true)
            val _ = composeRule.onNodeWithTag("settings_cache_legend_inactive_grids")
                .assertIsDisplayed()
                .assertTextContains("5.0 MB", substring = true)
            val _ = composeRule.onNodeWithTag("settings_cache_legend_shared_storage")
                .assertIsDisplayed()
                .assertTextContains("32.0 MB", substring = true)

            // Cached Grids panel lists both active grid and WebView-only inactive grid.
            val cachedGridsPanel = composeRule.onNodeWithTag("settings_cache_cached_grids_panel")
            val _ = cachedGridsPanel.performScrollTo()
            val _ = cachedGridsPanel.assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_grid_size_${Grid.AGNI.key}")
                .assertTextContains("10.0 MB")
            val _ = composeRule.onNodeWithTag("settings_cache_grid_meter_${Grid.AGNI.key}")
                .assertIsDisplayed()
                .assertRangeInfoEquals(ProgressBarRangeInfo(10f / 15f, 0f..1f, 10))
            val _ = composeRule.onNodeWithTag("settings_cache_grid_size_${Grid.OSGRID.key}")
                .assertTextContains("5.0 MB")
            val _ = composeRule.onNodeWithTag("settings_cache_grid_meter_${Grid.OSGRID.key}")
                .assertIsDisplayed()
                .assertRangeInfoEquals(ProgressBarRangeInfo(5f / 15f, 0f..1f, 10))

            // Shared App Storage panel displays ML Kit models and shared WebView overhead separately.
            val sharedPanel = composeRule.onNodeWithTag("settings_cache_shared_storage_panel")
            val _ = sharedPanel.performScrollTo()
            val _ = sharedPanel.assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_shared_size_${AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS}")
                .assertTextContains("30.0 MB")
            val _ = composeRule.onNodeWithTag("settings_cache_shared_size_${AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES}")
                .assertTextContains("2.0 MB")

            // Clear Current Grid dialog reports active-grid usage (10.0 MB), not app-wide total.
            val clearCurrentBtn = composeRule.onNodeWithTag("settings_cache_clear_current_grid")
            val _ = clearCurrentBtn.performScrollTo()
            val _ = clearCurrentBtn.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("(10.0 MB).", substring = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Cancel").performClick()
            composeRule.waitForIdle()

            // Clear All Grids dialog reports total reclaimable storage across all grids + shared caches (47.0 MB).
            val clearAllBtn = composeRule.onNodeWithTag("settings_cache_clear_all")
            val _ = clearAllBtn.performScrollTo()
            val _ = clearAllBtn.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("47.0 MB total", substring = true).assertIsDisplayed()
        } finally {
            host.cacheOverview.value = originalOverview
        }
    }

    @Test
    fun sharedStoragePanelRendersAllSevenContributorsAndUnknownFallbackSummingToSubtitle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val mib = AssetCacheManager.BYTES_PER_MIB

        val sharedContributors = linkedMapOf(
            AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES to 2L * mib,
            AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS to 10L * mib,
            AssetCacheManager.CONTRIBUTOR_FILAMAT_CACHE to 3L * mib,
            AssetCacheManager.CONTRIBUTOR_OUTFIT_LOOKBOOK to 0L,
            AssetCacheManager.CONTRIBUTOR_BUG_REPORTS to 4L * mib,
            AssetCacheManager.CONTRIBUTOR_CHAT_LOGS to 1L * mib,
            AssetCacheManager.CONTRIBUTOR_APPSEARCH_INDEX to 5L * mib,
            AssetCacheManager.CONTRIBUTOR_TRACK_JOURNAL to 2L * mib,
            "future_custom_store" to 6L * mib,
        )
        val expectedSharedTotal = sharedContributors.values.sum()

        val testOverview = CacheOverview(
            totalBytesUsed = 4L * mib,
            totalLimitBytes = 2048L * mib,
            freeDiskBytes = 4L * AssetCacheManager.BYTES_PER_GIB,
            externalLocation = false,
            rootPath = "/tmp/cache/grids/agni",
            buckets = CacheBucket.entries.map { bucket ->
                BucketStats(
                    bucket = bucket,
                    bytesUsed = if (bucket == CacheBucket.TEXTURES) 4L * mib else 0L,
                    limitBytes = 256L * mib,
                    entryCount = if (bucket == CacheBucket.TEXTURES) 1 else 0,
                    hits = 0L,
                    misses = 0L,
                    enabled = true,
                )
            },
            activeGridKey = Grid.AGNI.key,
            allGridsBytesUsed = 4L * mib,
            cachedGridCount = 1,
            gridEntries = listOf(
                GridCacheSummary(gridKey = Grid.AGNI.key, bytesUsed = 4L * mib, isActive = true),
            ),
            activeGridBytesUsed = 4L * mib,
            sharedExternalBytesUsed = expectedSharedTotal,
            sharedExternalContributorBytes = sharedContributors,
            sharedReclaimableExternalBytes = 12L * mib,
            sharedPreservedExternalBytes = expectedSharedTotal - 12L * mib,
            clearAllReclaimableBytes = 16L * mib,
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LazyColumn {
                            storageAndCacheSettingsItems(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(testOverview)
            }
            composeRule.waitForIdle()

            val sharedPanel = composeRule.onNodeWithTag("settings_cache_shared_storage_panel")
            val _ = sharedPanel.performScrollTo()
            val _ = sharedPanel.assertIsDisplayed()
            val _ = composeRule.onNodeWithText("33.0 MB shared across all grids", substring = true).assertIsDisplayed()

            // Zero-byte per-grid-only contributor is filtered out and never renders a 0 B shared row.
            composeRule.onNodeWithTag("settings_cache_shared_row_${AssetCacheManager.CONTRIBUTOR_OUTFIT_LOOKBOOK}")
                .assertDoesNotExist()

            val expectedLabels = mapOf(
                AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES to "Shared WebView Overhead",
                AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS to "Offline Translation Language Packs (ML Kit)",
                AssetCacheManager.CONTRIBUTOR_FILAMAT_CACHE to "Compiled Shader Materials",
                AssetCacheManager.CONTRIBUTOR_BUG_REPORTS to "Diagnostic Bug Reports",
                AssetCacheManager.CONTRIBUTOR_CHAT_LOGS to "Legacy Chat Transcripts",
                AssetCacheManager.CONTRIBUTOR_APPSEARCH_INDEX to "Legacy Search Index",
                AssetCacheManager.CONTRIBUTOR_TRACK_JOURNAL to app.getString(R.string.settings_cache_shared_track_journal_label),
                "future_custom_store" to "Future Custom Store",
            )
            for ((contributorId, bytes) in sharedContributors.filterValues { it > 0L }) {
                val row = composeRule.onNodeWithTag("settings_cache_shared_row_$contributorId")
                val _ = row.performScrollTo()
                val _ = row.assertIsDisplayed()
                val _ = composeRule.onNodeWithText(expectedLabels.getValue(contributorId)).assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("settings_cache_shared_size_$contributorId")
                    .assertTextContains(AssetCacheManager.formatBytes(bytes))
            }
        } finally {
            host.cacheOverview.value = originalOverview
        }
    }

    @Test
    fun cachedGridsAndClearDialogsReportExactReclaimableBytesExcludingPreservedData() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val mib = AssetCacheManager.BYTES_PER_MIB

        val agniReclaimable = 8L * mib
        val agniPreserved = 7L * mib
        val osgridReclaimable = 4L * mib
        val osgridPreserved = 5L * mib
        val sharedReclaimable = 12L * mib // webview (2 MB) + translation (10 MB)
        val sharedPreserved = 15L * mib // filamat + bug reports + legacy chat + appsearch

        val testOverview = CacheOverview(
            totalBytesUsed = agniReclaimable + agniPreserved,
            totalLimitBytes = 2048L * mib,
            freeDiskBytes = 4L * AssetCacheManager.BYTES_PER_GIB,
            externalLocation = false,
            rootPath = "/tmp/cache/grids/agni",
            buckets = CacheBucket.entries.map { bucket ->
                BucketStats(
                    bucket = bucket,
                    bytesUsed = if (bucket == CacheBucket.TEXTURES) agniReclaimable else 0L,
                    limitBytes = 256L * mib,
                    entryCount = if (bucket == CacheBucket.TEXTURES) 1 else 0,
                    hits = 0L,
                    misses = 0L,
                    enabled = true,
                )
            },
            activeGridKey = Grid.AGNI.key,
            allGridsBytesUsed = agniReclaimable + agniPreserved + osgridReclaimable + osgridPreserved,
            cachedGridCount = 2,
            gridEntries = listOf(
                GridCacheSummary(
                    gridKey = Grid.AGNI.key,
                    bytesUsed = agniReclaimable + agniPreserved,
                    isActive = true,
                    reclaimableBytes = agniReclaimable,
                    preservedBytes = agniPreserved,
                ),
                GridCacheSummary(
                    gridKey = Grid.OSGRID.key,
                    bytesUsed = osgridReclaimable + osgridPreserved,
                    isActive = false,
                    reclaimableBytes = osgridReclaimable,
                    preservedBytes = osgridPreserved,
                ),
            ),
            activeGridBytesUsed = agniReclaimable + agniPreserved,
            sharedExternalBytesUsed = sharedReclaimable + sharedPreserved,
            sharedExternalContributorBytes = linkedMapOf(
                AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES to 2L * mib,
                AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS to 10L * mib,
                AssetCacheManager.CONTRIBUTOR_FILAMAT_CACHE to 6L * mib,
                AssetCacheManager.CONTRIBUTOR_BUG_REPORTS to 5L * mib,
                AssetCacheManager.CONTRIBUTOR_CHAT_LOGS to 1L * mib,
                AssetCacheManager.CONTRIBUTOR_APPSEARCH_INDEX to 3L * mib,
            ),
            activeGridReclaimableBytes = agniReclaimable,
            activeGridPreservedBytes = agniPreserved,
            allGridsReclaimableBytes = agniReclaimable + osgridReclaimable,
            allGridsPreservedBytes = agniPreserved + osgridPreserved,
            sharedReclaimableExternalBytes = sharedReclaimable,
            sharedPreservedExternalBytes = sharedPreserved,
            clearAllReclaimableBytes = agniReclaimable + osgridReclaimable + sharedReclaimable,
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LazyColumn {
                            storageAndCacheSettingsItems(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(testOverview)
            }
            composeRule.waitForIdle()

            // Cached Grids rows show reclaimable bytes and preserved bytes separately.
            val cachedGridsPanel = composeRule.onNodeWithTag("settings_cache_cached_grids_panel")
            val _ = cachedGridsPanel.performScrollTo()
            val _ = cachedGridsPanel.assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_grid_size_${Grid.AGNI.key}")
                .assertTextContains("8.0 MB")
            val _ = composeRule.onNodeWithTag("settings_cache_grid_preserved_${Grid.AGNI.key}")
                .assertTextContains("7.0 MB preserved", substring = true)
            val _ = composeRule.onNodeWithTag("settings_cache_grid_size_${Grid.OSGRID.key}")
                .assertTextContains("4.0 MB")
            val _ = composeRule.onNodeWithTag("settings_cache_grid_preserved_${Grid.OSGRID.key}")
                .assertTextContains("5.0 MB preserved", substring = true)

            // Inactive grid clear dialog reports 4.0 MB (not 9.0 MB including preserved chat logs).
            val clearOsgridBtn = composeRule.onNodeWithTag("settings_cache_clear_grid_${Grid.OSGRID.key}")
            val _ = clearOsgridBtn.performScrollTo()
            val _ = clearOsgridBtn.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("(4.0 MB)", substring = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_clear_grid_dismiss").performClick()
            composeRule.waitForIdle()

            // Clear Current Grid dialog reports 8.0 MB (not 15.0 MB including preserved chat logs).
            val clearCurrentBtn = composeRule.onNodeWithTag("settings_cache_clear_current_grid")
            val _ = clearCurrentBtn.performScrollTo()
            val _ = clearCurrentBtn.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("(8.0 MB)", substring = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Cancel").performClick()
            composeRule.waitForIdle()

            // Clear All Grids dialog reports 24.0 MB (8 + 4 + 12), excluding 12 MB per-grid chat logs and 15 MB preserved shared stores.
            val clearAllBtn = composeRule.onNodeWithTag("settings_cache_clear_all")
            val _ = clearAllBtn.performScrollTo()
            val _ = clearAllBtn.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("24.0 MB total", substring = true).assertIsDisplayed()
        } finally {
            host.cacheOverview.value = originalOverview
        }
    }

    @Test
    fun cacheScreenSeparatesPrefsPoliciesFromCacheUsageAndBreakdowns() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value

        val agniBytes = 10L * AssetCacheManager.BYTES_PER_MIB
        val osgridBytes = 5L * AssetCacheManager.BYTES_PER_MIB
        val mlKitBytes = 30L * AssetCacheManager.BYTES_PER_MIB
        val sharedWebViewBytes = 2L * AssetCacheManager.BYTES_PER_MIB

        val testOverview = CacheOverview(
            totalBytesUsed = agniBytes,
            totalLimitBytes = 2048L * AssetCacheManager.BYTES_PER_MIB,
            freeDiskBytes = 4L * AssetCacheManager.BYTES_PER_GIB,
            externalLocation = false,
            rootPath = "/tmp/cache/grids/agni",
            buckets = CacheBucket.entries.map { bucket ->
                BucketStats(
                    bucket = bucket,
                    bytesUsed = if (bucket == CacheBucket.TEXTURES) agniBytes else 0L,
                    limitBytes = 256L * AssetCacheManager.BYTES_PER_MIB,
                    entryCount = if (bucket == CacheBucket.TEXTURES) 1 else 0,
                    hits = 0L,
                    misses = 0L,
                    enabled = true,
                )
            },
            activeGridKey = Grid.AGNI.key,
            allGridsBytesUsed = agniBytes + osgridBytes,
            cachedGridCount = 2,
            gridEntries = listOf(
                GridCacheSummary(gridKey = Grid.AGNI.key, bytesUsed = agniBytes, isActive = true),
                GridCacheSummary(gridKey = Grid.OSGRID.key, bytesUsed = osgridBytes, isActive = false),
            ),
            externalContributorBytes = mapOf(
                AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS to mlKitBytes,
                AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES to osgridBytes + sharedWebViewBytes,
            ),
            externalContributorsTotalBytes = mlKitBytes + osgridBytes + sharedWebViewBytes,
            activeGridBytesUsed = agniBytes,
            sharedExternalBytesUsed = mlKitBytes + sharedWebViewBytes,
            sharedExternalContributorBytes = mapOf(
                AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS to mlKitBytes,
                AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES to sharedWebViewBytes,
            ),
        )
        try {
            host.subViews.reset()
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        CacheScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(testOverview)
            }
            composeRule.waitForIdle()

            // Default Cache tab shows usage overview, purge controls, itemized bucket cards, and saved passwords panel.
            val _ = composeRule.onNodeWithTag("cache_subview_cache").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_clear_current_grid").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_clear_all").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_cached_grids_panel").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_shared_storage_panel").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_bucket_card_textures").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_toggle_textures").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_clear_textures").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_saved_passwords_panel").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_clear_saved_passwords").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("settings_cache_budget_slider").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_limit_input").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_external_switch").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_autopurge_switch").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_purge_now").assertDoesNotExist()

            // Switch to Prefs tab -> policy & limit controls appear; usage breakdowns & purge buttons hide.
            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CACHE, "prefs")
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("cache_subview_prefs").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_budget_slider").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_limit_input").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_external_switch").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_autopurge_switch").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_purge_now").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("settings_cache_clear_current_grid").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_clear_all").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_cached_grids_panel").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_shared_storage_panel").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_bucket_card_textures").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_toggle_textures").assertDoesNotExist()
        } finally {
            host.cacheOverview.value = originalOverview
            host.subViews.reset()
        }
    }

    @Test
    fun sharedStoragePanelHidesWhenAllSharedEntriesAreZeroAndChartShowsActiveGridExternal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val mib = AssetCacheManager.BYTES_PER_MIB

        val bucketBytes = 6L * mib
        val activeGridExternalBytes = 4L * mib
        val testOverview = CacheOverview(
            totalBytesUsed = bucketBytes + activeGridExternalBytes,
            totalLimitBytes = 2048L * mib,
            freeDiskBytes = 4L * AssetCacheManager.BYTES_PER_GIB,
            externalLocation = false,
            rootPath = "/tmp/cache/grids/agni",
            buckets = CacheBucket.entries.map { bucket ->
                BucketStats(
                    bucket = bucket,
                    bytesUsed = if (bucket == CacheBucket.TEXTURES) bucketBytes else 0L,
                    limitBytes = 256L * mib,
                    entryCount = if (bucket == CacheBucket.TEXTURES) 1 else 0,
                    hits = 0L,
                    misses = 0L,
                    enabled = true,
                )
            },
            activeGridKey = Grid.AGNI.key,
            allGridsBytesUsed = bucketBytes + activeGridExternalBytes,
            cachedGridCount = 1,
            gridEntries = listOf(
                GridCacheSummary(
                    gridKey = Grid.AGNI.key,
                    bytesUsed = bucketBytes + activeGridExternalBytes,
                    isActive = true,
                ),
            ),
            activeGridBytesUsed = bucketBytes + activeGridExternalBytes,
            sharedExternalBytesUsed = 0L,
            sharedExternalContributorBytes = linkedMapOf(
                AssetCacheManager.CONTRIBUTOR_OUTFIT_LOOKBOOK to 0L,
                AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_THUMBNAILS to 0L,
                AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_INDEX to 0L,
                AssetCacheManager.CONTRIBUTOR_OFFLINE_OUTBOX to 0L,
                AssetCacheManager.CONTRIBUTOR_TRACK_JOURNAL to 0L,
            ),
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LazyColumn {
                            storageAndCacheSettingsItems(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(testOverview)
            }
            composeRule.waitForIdle()

            // Stacked chart includes active-grid external storage (6 + 4 = 10.0 MB).
            val _ = composeRule.onNodeWithTag("settings_cache_stacked_chart")
                .assertIsDisplayed()
                .assertContentDescriptionContains("10.0 MB", substring = true)
            val _ = composeRule.onNodeWithTag("settings_cache_legend_active_grid_external")
                .assertIsDisplayed()
                .assertTextContains("4.0 MB", substring = true)
            composeRule.onNodeWithTag("settings_cache_legend_inactive_grids").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_legend_shared_storage").assertDoesNotExist()

            // Shared App Storage panel hides completely when only 0 B per-grid contributors exist.
            composeRule.onNodeWithTag("settings_cache_shared_storage_panel").assertDoesNotExist()
        } finally {
            host.cacheOverview.value = originalOverview
        }
    }

    @Test
    fun sharedStoragePanelRendersLocalizedLabelsForStagingCacheContributors() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val mib = AssetCacheManager.BYTES_PER_MIB

        val stagingContributors = linkedMapOf(
            AssetCacheManager.CONTRIBUTOR_UPDATE_APKS to 12L * mib,
            AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS to 4L * mib,
            AssetCacheManager.CONTRIBUTOR_UI_SOUNDS to 2L * mib,
            AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES to 6L * mib,
            AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL to 8L * mib,
            AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP to 10L * mib,
            AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE to 5L * mib,
        )
        val totalShared = stagingContributors.values.sum()
        val testOverview = CacheOverview(
            totalBytesUsed = 0L,
            totalLimitBytes = 2048L * mib,
            freeDiskBytes = 4L * AssetCacheManager.BYTES_PER_GIB,
            externalLocation = false,
            rootPath = "/tmp/cache/grids/agni",
            buckets = CacheBucket.entries.map { bucket ->
                BucketStats(
                    bucket = bucket,
                    bytesUsed = 0L,
                    limitBytes = 256L * mib,
                    entryCount = 0,
                    hits = 0L,
                    misses = 0L,
                    enabled = true,
                )
            },
            activeGridKey = Grid.AGNI.key,
            allGridsBytesUsed = 0L,
            cachedGridCount = 1,
            gridEntries = listOf(
                GridCacheSummary(gridKey = Grid.AGNI.key, bytesUsed = 0L, isActive = true),
            ),
            activeGridBytesUsed = 0L,
            sharedExternalBytesUsed = totalShared,
            sharedExternalContributorBytes = stagingContributors,
            sharedReclaimableExternalBytes = totalShared,
            sharedPreservedExternalBytes = 0L,
            clearAllReclaimableBytes = totalShared,
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LazyColumn {
                            storageAndCacheSettingsItems(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(testOverview)
            }
            composeRule.waitForIdle()

            val expectedLabels = mapOf(
                AssetCacheManager.CONTRIBUTOR_UPDATE_APKS to app.getString(R.string.settings_cache_shared_update_apks_label),
                AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS to app.getString(R.string.settings_cache_shared_exports_label),
                AssetCacheManager.CONTRIBUTOR_UI_SOUNDS to app.getString(R.string.settings_cache_shared_ui_sounds_label),
                AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES to app.getString(R.string.settings_cache_shared_inbound_shares_label),
                AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL to app.getString(R.string.settings_cache_shared_bulk_upload_spool_label),
                AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP to app.getString(R.string.settings_cache_shared_video_clip_temp_label),
                AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE to app.getString(R.string.settings_cache_shared_collada_export_stage_label),
            )
            for ((contributorId, bytes) in stagingContributors) {
                val row = composeRule.onNodeWithTag("settings_cache_shared_row_$contributorId")
                val _ = row.performScrollTo()
                val _ = row.assertIsDisplayed()
                val _ = composeRule.onNodeWithText(expectedLabels.getValue(contributorId)).assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("settings_cache_shared_size_$contributorId")
                    .assertTextContains(AssetCacheManager.formatBytes(bytes))
            }
        } finally {
            host.cacheOverview.value = originalOverview
        }
    }

    @Test
    fun studioBuildSyncContributorRendersLocalizedLabelAndByteSize() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val syncBytes = 128L * 1024L
        val contributors = linkedMapOf(
            AssetCacheManager.CONTRIBUTOR_STUDIO_BUILD_SYNC to syncBytes,
        )
        val testOverview = originalOverview.copy(
            totalBytesUsed = syncBytes,
            cachedGridCount = 1,
            gridEntries = listOf(
                GridCacheSummary(gridKey = Grid.AGNI.key, bytesUsed = 0L, isActive = true),
            ),
            activeGridBytesUsed = 0L,
            sharedExternalBytesUsed = syncBytes,
            sharedExternalContributorBytes = contributors,
            sharedReclaimableExternalBytes = 0L,
            sharedPreservedExternalBytes = syncBytes,
            clearAllReclaimableBytes = 0L,
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LazyColumn {
                            storageAndCacheSettingsItems(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(testOverview)
            }
            composeRule.waitForIdle()

            val expectedLabel = app.getString(R.string.settings_cache_shared_studio_build_sync_label)
            val row = composeRule.onNodeWithTag("settings_cache_shared_row_${AssetCacheManager.CONTRIBUTOR_STUDIO_BUILD_SYNC}")
            val _ = row.performScrollTo()
            val _ = row.assertIsDisplayed()
            val _ = composeRule.onNodeWithText(expectedLabel).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_shared_size_${AssetCacheManager.CONTRIBUTOR_STUDIO_BUILD_SYNC}")
                .assertTextContains(AssetCacheManager.formatBytes(syncBytes))
        } finally {
            host.cacheOverview.value = originalOverview
        }
    }

    @Test
    fun groupNoticeDigestContributorRendersLocalizedLabelAndByteSize() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val digestBytes = 64L * 1024L
        val contributors = linkedMapOf(
            AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_DIGEST to digestBytes,
        )
        val testOverview = originalOverview.copy(
            totalBytesUsed = digestBytes,
            cachedGridCount = 1,
            gridEntries = listOf(
                GridCacheSummary(gridKey = Grid.AGNI.key, bytesUsed = 0L, isActive = true),
            ),
            activeGridBytesUsed = 0L,
            sharedExternalBytesUsed = digestBytes,
            sharedExternalContributorBytes = contributors,
            sharedReclaimableExternalBytes = digestBytes,
            sharedPreservedExternalBytes = 0L,
            clearAllReclaimableBytes = digestBytes,
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LazyColumn {
                            storageAndCacheSettingsItems(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(testOverview)
            }
            composeRule.waitForIdle()

            val expectedLabel = app.getString(R.string.settings_cache_shared_group_notice_digest_label)
            val row = composeRule.onNodeWithTag("settings_cache_shared_row_${AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_DIGEST}")
            val _ = row.performScrollTo()
            val _ = row.assertIsDisplayed()
            val _ = composeRule.onNodeWithText(expectedLabel).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_shared_size_${AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_DIGEST}")
                .assertTextContains(AssetCacheManager.formatBytes(digestBytes))
        } finally {
            host.cacheOverview.value = originalOverview
        }
    }

    @Test
    fun clearAllDialogExcludesSharedWebViewOverheadAndProtectedTranslationPacksWhileKeepingSharedRows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val mib = AssetCacheManager.BYTES_PER_MIB

        val agniBytes = 10L * mib
        val osgridBytes = 5L * mib
        val sharedWebViewBytes = 2L * mib
        val mlKitTotalBytes = 90L * mib
        val mlKitReclaimableBytes = 30L * mib
        val totalSharedBytes = sharedWebViewBytes + mlKitTotalBytes
        val expectedClearAllReclaimable = agniBytes + osgridBytes + mlKitReclaimableBytes

        val testOverview = CacheOverview(
            totalBytesUsed = agniBytes,
            totalLimitBytes = 2048L * mib,
            freeDiskBytes = 4L * AssetCacheManager.BYTES_PER_GIB,
            externalLocation = false,
            rootPath = "/tmp/cache/grids/agni",
            buckets = CacheBucket.entries.map { bucket ->
                BucketStats(
                    bucket = bucket,
                    bytesUsed = if (bucket == CacheBucket.TEXTURES) agniBytes else 0L,
                    limitBytes = 256L * mib,
                    entryCount = if (bucket == CacheBucket.TEXTURES) 1 else 0,
                    hits = 0L,
                    misses = 0L,
                    enabled = true,
                )
            },
            activeGridKey = Grid.AGNI.key,
            allGridsBytesUsed = agniBytes + osgridBytes,
            cachedGridCount = 2,
            gridEntries = listOf(
                GridCacheSummary(gridKey = Grid.AGNI.key, bytesUsed = agniBytes, isActive = true),
                GridCacheSummary(gridKey = Grid.OSGRID.key, bytesUsed = osgridBytes, isActive = false),
            ),
            externalContributorBytes = mapOf(
                AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS to mlKitTotalBytes,
                AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES to osgridBytes + sharedWebViewBytes,
            ),
            externalContributorsTotalBytes = mlKitTotalBytes + osgridBytes + sharedWebViewBytes,
            activeGridBytesUsed = agniBytes,
            sharedExternalBytesUsed = totalSharedBytes,
            sharedExternalContributorBytes = mapOf(
                AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS to mlKitTotalBytes,
                AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES to sharedWebViewBytes,
            ),
            sharedReclaimableExternalBytes = mlKitReclaimableBytes,
            sharedPreservedExternalBytes = totalSharedBytes - mlKitReclaimableBytes,
            clearAllReclaimableBytes = expectedClearAllReclaimable,
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LazyColumn {
                            storageAndCacheSettingsItems(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(testOverview)
            }
            composeRule.waitForIdle()

            // Shared App Storage rows still display full on-disk sizes (90.0 MB and 2.0 MB).
            val sharedPanel = composeRule.onNodeWithTag("settings_cache_shared_storage_panel")
            val _ = sharedPanel.performScrollTo()
            val _ = sharedPanel.assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_shared_size_${AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS}")
                .assertTextContains("90.0 MB")
            val _ = composeRule.onNodeWithTag("settings_cache_shared_size_${AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES}")
                .assertTextContains("2.0 MB")

            // Clear All Grids dialog promises only 45.0 MB total (10 + 5 + 30), excluding 2 MB WebView overhead and 60 MB protected packs.
            val clearAllBtn = composeRule.onNodeWithTag("settings_cache_clear_all")
            val _ = clearAllBtn.performScrollTo()
            val _ = clearAllBtn.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("45.0 MB total", substring = true).assertIsDisplayed()
        } finally {
            host.cacheOverview.value = originalOverview
        }
    }

    @Test
    fun sharedStoragePanelRendersLocalizedSpatialPinsAndPerformanceDeckLabels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val mib = AssetCacheManager.BYTES_PER_MIB
        val pinsBytes = 2L * mib
        val deckBytes = 1L * mib
        val soundboardBytes = 512L * 1024L
        val shortcutsBytes = 256L * 1024L
        val wishlistsBytes = 128L * 1024L
        val smartCollectionsBytes = 96L * 1024L
        val itemTagsBytes = 64L * 1024L
        val passportBytes = 32L * 1024L
        val totalShared = pinsBytes + deckBytes + soundboardBytes + shortcutsBytes + wishlistsBytes +
            smartCollectionsBytes + itemTagsBytes + passportBytes

        val testOverview = CacheOverview(
            totalBytesUsed = 4L * mib,
            totalLimitBytes = 2048L * mib,
            freeDiskBytes = 4L * AssetCacheManager.BYTES_PER_GIB,
            externalLocation = false,
            rootPath = "/tmp/cache/grids/agni",
            buckets = CacheBucket.entries.map { bucket ->
                BucketStats(
                    bucket = bucket,
                    bytesUsed = if (bucket == CacheBucket.TEXTURES) 4L * mib else 0L,
                    limitBytes = 256L * mib,
                    entryCount = if (bucket == CacheBucket.TEXTURES) 1 else 0,
                    hits = 0L,
                    misses = 0L,
                    enabled = true,
                )
            },
            activeGridKey = Grid.AGNI.key,
            allGridsBytesUsed = 4L * mib,
            cachedGridCount = 1,
            gridEntries = listOf(
                GridCacheSummary(gridKey = Grid.AGNI.key, bytesUsed = 4L * mib, isActive = true),
            ),
            activeGridBytesUsed = 4L * mib,
            sharedExternalBytesUsed = totalShared + pinsBytes + deckBytes,
            sharedExternalContributorBytes = linkedMapOf(
                AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS to pinsBytes,
                AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK to deckBytes,
                AssetCacheManager.CONTRIBUTOR_GESTURE_SOUNDBOARD to soundboardBytes,
                AssetCacheManager.CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS to shortcutsBytes,
                AssetCacheManager.CONTRIBUTOR_SHOPPING_WISHLISTS to wishlistsBytes,
                AssetCacheManager.CONTRIBUTOR_MUTE_LIST_CACHE to pinsBytes,
                AssetCacheManager.CONTRIBUTOR_PREFS_USER_BLOBS to deckBytes,
                AssetCacheManager.CONTRIBUTOR_INVENTORY_SMART_COLLECTIONS to smartCollectionsBytes,
                AssetCacheManager.CONTRIBUTOR_INVENTORY_ITEM_TAGS to itemTagsBytes,
                AssetCacheManager.CONTRIBUTOR_HYPERGRID_PASSPORT to passportBytes,
            ),
            sharedReclaimableExternalBytes = pinsBytes,
            sharedPreservedExternalBytes = totalShared + deckBytes,
            clearAllReclaimableBytes = 4L * mib + pinsBytes,
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LazyColumn {
                            storageAndCacheSettingsItems(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(testOverview)
            }
            composeRule.waitForIdle()

            val expectedEntries = listOf(
                Triple(
                    AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS,
                    app.getString(R.string.settings_cache_shared_spatial_pins_label),
                    pinsBytes,
                ),
                Triple(
                    AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK,
                    app.getString(R.string.settings_cache_shared_performance_deck_label),
                    deckBytes,
                ),
                Triple(
                    AssetCacheManager.CONTRIBUTOR_GESTURE_SOUNDBOARD,
                    app.getString(R.string.settings_cache_shared_gesture_soundboard_label),
                    soundboardBytes,
                ),
                Triple(
                    AssetCacheManager.CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS,
                    app.getString(R.string.settings_cache_shared_script_dialog_shortcuts_label),
                    shortcutsBytes,
                ),
                Triple(
                    AssetCacheManager.CONTRIBUTOR_SHOPPING_WISHLISTS,
                    app.getString(R.string.settings_cache_shared_shopping_wishlists_label),
                    wishlistsBytes,
                ),
                Triple(
                    AssetCacheManager.CONTRIBUTOR_MUTE_LIST_CACHE,
                    app.getString(R.string.settings_cache_shared_mute_list_cache_label),
                    pinsBytes,
                ),
                Triple(
                    AssetCacheManager.CONTRIBUTOR_PREFS_USER_BLOBS,
                    app.getString(R.string.settings_cache_shared_prefs_user_blobs_label),
                    deckBytes,
                ),
                Triple(
                    AssetCacheManager.CONTRIBUTOR_INVENTORY_SMART_COLLECTIONS,
                    app.getString(R.string.settings_cache_shared_inventory_smart_collections_label),
                    smartCollectionsBytes,
                ),
                Triple(
                    AssetCacheManager.CONTRIBUTOR_INVENTORY_ITEM_TAGS,
                    app.getString(R.string.settings_cache_shared_inventory_item_tags_label),
                    itemTagsBytes,
                ),
                Triple(
                    AssetCacheManager.CONTRIBUTOR_HYPERGRID_PASSPORT,
                    app.getString(R.string.settings_cache_shared_hypergrid_passport_label),
                    passportBytes,
                ),
            )
            for ((contributorId, expectedLabel, bytes) in expectedEntries) {
                val row = composeRule.onNodeWithTag("settings_cache_shared_row_$contributorId")
                val _ = row.performScrollTo()
                val _ = row.assertIsDisplayed()
                val _ = composeRule.onNodeWithText(expectedLabel).assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("settings_cache_shared_size_$contributorId")
                    .assertTextContains(AssetCacheManager.formatBytes(bytes))
            }
        } finally {
            host.cacheOverview.value = originalOverview
        }
    }

    @Test
    fun sharedStorageBreakdownRendersLocalizedGroupNoticeComposerLabel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val composerBytes = 64L * 1024L
        val testOverview = originalOverview.copy(
            totalBytesUsed = composerBytes,
            sharedExternalBytesUsed = composerBytes,
            sharedExternalContributorBytes = mapOf(
                AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER to composerBytes,
            ),
            externalContributorBytes = mapOf(
                AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER to composerBytes,
            ),
            allGridsReclaimableBytes = 0L,
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LazyColumn {
                            storageAndCacheSettingsItems(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(testOverview)
            }
            composeRule.waitForIdle()

            val expectedLabel = app.getString(R.string.settings_cache_shared_group_notice_composer_label)
            val row = composeRule.onNodeWithTag("settings_cache_shared_row_${AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER}")
            val _ = row.performScrollTo()
            val _ = row.assertIsDisplayed()
            val _ = composeRule.onNodeWithText(expectedLabel).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_shared_size_${AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER}")
                .assertTextContains(AssetCacheManager.formatBytes(composerBytes))
        } finally {
            host.cacheOverview.value = originalOverview
        }
    }

    @Test
    fun cachedGridsPanelDisablesClearWhenReclaimableBytesAreZeroAndKeepsPreservedOnlyRowVisible() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        val mib = AssetCacheManager.BYTES_PER_MIB

        val testOverview = originalOverview.copy(
            totalBytesUsed = 0L,
            activeGridKey = Grid.AGNI.key,
            allGridsBytesUsed = 7L * mib,
            cachedGridCount = 2,
            gridEntries = listOf(
                GridCacheSummary(
                    gridKey = Grid.AGNI.key,
                    bytesUsed = 0L,
                    isActive = true,
                    reclaimableBytes = 0L,
                    preservedBytes = 0L,
                ),
                GridCacheSummary(
                    gridKey = Grid.OSGRID.key,
                    bytesUsed = 3L * mib,
                    isActive = false,
                    reclaimableBytes = 0L,
                    preservedBytes = 3L * mib,
                ),
                GridCacheSummary(
                    gridKey = Grid.ADITI.key,
                    bytesUsed = 4L * mib,
                    isActive = false,
                    reclaimableBytes = 4L * mib,
                    preservedBytes = 0L,
                ),
            ),
            activeGridBytesUsed = 0L,
            activeGridReclaimableBytes = 0L,
            allGridsReclaimableBytes = 4L * mib,
            allGridsPreservedBytes = 3L * mib,
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LazyColumn {
                            storageAndCacheSettingsItems(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                host.setCacheOverviewForTest(testOverview)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("settings_cache_cached_grids_panel").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_clear_grid_${Grid.AGNI.key}")
                .performScrollTo()
                .assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("settings_cache_grid_preserved_${Grid.OSGRID.key}")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains("3.0 MB preserved", substring = true)
            val _ = composeRule.onNodeWithTag("settings_cache_clear_grid_${Grid.OSGRID.key}")
                .performScrollTo()
                .assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("settings_cache_clear_grid_${Grid.ADITI.key}")
                .performScrollTo()
                .assertIsEnabled()
        } finally {
            host.cacheOverview.value = originalOverview
        }
    }
}
