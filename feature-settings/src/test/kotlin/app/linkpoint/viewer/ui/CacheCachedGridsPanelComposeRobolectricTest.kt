package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheOverview
import app.linkpoint.core.cache.GridCacheSummary
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CacheCachedGridsPanelComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun perGridClearButtonRequiresReclaimableBytesAndIdleCache() {
        val mib = AssetCacheManager.BYTES_PER_MIB
        val overview = CacheOverview(
            totalBytesUsed = 0L,
            totalLimitBytes = 1024L * mib,
            freeDiskBytes = 4L * AssetCacheManager.BYTES_PER_GIB,
            externalLocation = false,
            rootPath = "/tmp/cache/grids/agni",
            buckets = emptyList(),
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
        )
        val isBusyState = mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        CacheCachedGridsPanelContent(
                            overview = overview,
                            storageAccent = Color.Cyan,
                            isCacheBusy = isBusyState.value,
                            resolveGridDisplayLabel = { it.uppercase() },
                            onRequestClearGrid = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Active 0 B grid stays visible with Clear disabled.
        val _ = composeRule.onNodeWithTag("settings_cache_grid_row_${Grid.AGNI.key}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_cache_clear_grid_${Grid.AGNI.key}").assertIsNotEnabled()

        // Preserved-only inactive grid stays visible with its preserved note and Clear disabled.
        val _ = composeRule.onNodeWithTag("settings_cache_grid_row_${Grid.OSGRID.key}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_cache_grid_preserved_${Grid.OSGRID.key}")
            .assertIsDisplayed()
            .assertTextContains("3.0 MB preserved", substring = true)
        val _ = composeRule.onNodeWithTag("settings_cache_clear_grid_${Grid.OSGRID.key}").assertIsNotEnabled()

        // Reclaimable inactive grid enables Clear while idle and disables it while busy.
        val _ = composeRule.onNodeWithTag("settings_cache_clear_grid_${Grid.ADITI.key}").assertIsEnabled()

        composeRule.runOnUiThread {
            isBusyState.value = true
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_cache_clear_grid_${Grid.ADITI.key}").assertIsNotEnabled()
    }
}
