package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.BucketStats
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.CacheOverview
import app.linkpoint.core.cache.GridCacheSummary
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.CacheOperationState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.clearAllSavedPasswords
import app.linkpoint.viewer.data.savedPasswordCount
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.ui.components.CapacitySegmentedMeter
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LocalHapticsEnabled
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableReflowRowOrColumn
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStackedTrack
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.TrackSegment
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import java.util.Locale
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

private val CACHE_PRESETS_MB = listOf(512, 2048, 10240, 25600, 51200, 102400)

private val MIN_FREE_DISK_PRESETS_MB = listOf(256, 512, 1024, 2048)

@Composable
private fun cachePresetLabel(presetMb: Int): String = if (presetMb >= 1024 && presetMb % 1024 == 0) {
    viewerStringResource("settings_cache_size_gb", "%1\$d GB", presetMb / 1024)
} else {
    viewerStringResource("settings_cache_size_mb", "%1\$d MB", presetMb)
}

object CacheLimitInputCodec {
    /**
     * Parses a user-entered cache size in GB ([inGb] = true) or MB ([inGb] = false) and returns
     * the equivalent MiB value if within `[256 MB, 100 GB (102,400 MB)]`, or `null` if invalid
     * or out of range.
     */
    fun parseToMb(
        raw: String,
        inGb: Boolean,
        locale: Locale = Locale.getDefault(),
    ): Int? {
        val parsed = LocaleFormatters.parseDecimalDouble(raw, locale) ?: return null
        if (parsed <= 0.0) return null
        val mbDouble = if (inGb) parsed * 1024.0 else parsed
        val rounded = mbDouble.roundToInt()
        if (mbDouble < AssetCacheManager.MIN_TOTAL_CACHE_MB - 0.5 ||
            mbDouble > AssetCacheManager.MAX_TOTAL_CACHE_MB + 0.5
        ) {
            return null
        }
        return rounded.coerceIn(AssetCacheManager.MIN_TOTAL_CACHE_MB, AssetCacheManager.MAX_TOTAL_CACHE_MB)
    }

    fun formatForInput(
        mb: Int,
        inGb: Boolean,
        locale: Locale = Locale.getDefault(),
    ): String = if (!inGb) {
        mb.toString()
    } else {
        val gb = mb.toDouble() / 1024.0
        if (mb % 1024 == 0) {
            (mb / 1024).toString()
        } else {
            LocaleFormatters.formatTrimmedDecimal(gb, maxDecimals = 2, locale = locale)
        }
    }
}

private fun bucketAccentColor(
    bucket: CacheBucket,
    cs: ColorScheme,
    trackFill: Color,
    highContrast: Boolean,
): Color {
    val backdrops = listOf(trackFill, cs.surfaceContainer)
    return when (bucket) {
        CacheBucket.SOUNDS -> ColorContrast.resolveNonTextAccent(
            candidate = cs.primary,
            backdrops = backdrops,
            highContrast = highContrast,
        )

        CacheBucket.STREAMING -> ColorContrast.resolveNonTextAccent(
            candidate = cs.secondary,
            backdrops = backdrops,
            highContrast = highContrast,
        )

        CacheBucket.TEXTURES -> ColorContrast.resolveNonTextAccent(
            candidate = cs.tertiary,
            backdrops = backdrops,
            highContrast = highContrast,
        )

        CacheBucket.MESHES_ASSETS -> ColorContrast.resolveNonTextAccent(
            candidate = cs.primary,
            backdrops = backdrops,
            preferredTintWeight = 0.55f,
            highContrast = highContrast,
        )

        CacheBucket.GLTF_ASSETS -> ColorContrast.resolveNonTextAccent(
            candidate = cs.tertiary,
            backdrops = backdrops,
            preferredTintWeight = 0.72f,
            highContrast = highContrast,
        )

        CacheBucket.DOWNLOADS -> ColorContrast.resolveNonTextAccent(
            candidate = cs.secondary,
            backdrops = backdrops,
            preferredTintWeight = 0.55f,
            highContrast = highContrast,
        )
    }
}

private fun activeGridExternalAccentColor(
    cs: ColorScheme,
    infoColor: Color,
    trackFill: Color,
    highContrast: Boolean,
): Color = ColorContrast.resolveNonTextAccent(
    candidate = infoColor,
    backdrops = listOf(trackFill, cs.surfaceContainer),
    highContrast = highContrast,
)

private fun inactiveGridsAccentColor(
    cs: ColorScheme,
    trackFill: Color,
    highContrast: Boolean,
): Color = ColorContrast.resolveNonTextAccent(
    candidate = cs.outline,
    backdrops = listOf(trackFill, cs.surfaceContainer),
    highContrast = highContrast,
)

private fun sharedStorageAccentColor(
    cs: ColorScheme,
    trackFill: Color,
    highContrast: Boolean,
): Color = ColorContrast.resolveNonTextAccent(
    candidate = cs.onSurfaceVariant,
    backdrops = listOf(trackFill, cs.surfaceContainer),
    highContrast = highContrast,
)

@Composable
private fun CacheStackedUsageChart(
    buckets: List<BucketStats>,
    activeGridExternalBytes: Long,
    inactiveGridsBytes: Long,
    sharedAppStorageBytes: Long,
    totalUsedBytes: Long,
    totalLimitBytes: Long,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast
    val segmentColors =
        remember(cs, lp.trackFill, highContrast) {
            CacheBucket.entries.associateWith { bucketAccentColor(it, cs, lp.trackFill, highContrast) }
        }
    val activeGridExternalColor = remember(cs, lp.info, lp.trackFill, highContrast) {
        activeGridExternalAccentColor(cs, lp.info, lp.trackFill, highContrast)
    }
    val inactiveGridsColor = remember(cs, lp.trackFill, highContrast) {
        inactiveGridsAccentColor(cs, lp.trackFill, highContrast)
    }
    val sharedStorageColor = remember(cs, lp.trackFill, highContrast) {
        sharedStorageAccentColor(cs, lp.trackFill, highContrast)
    }
    val bucketBytes = buckets.sumOf { it.bytesUsed.coerceAtLeast(0L) }
    val plottedTotal = maxOf(
        bucketBytes +
            activeGridExternalBytes.coerceAtLeast(0L) +
            inactiveGridsBytes.coerceAtLeast(0L) +
            sharedAppStorageBytes.coerceAtLeast(0L),
        totalUsedBytes.coerceAtLeast(0L),
    )
    val denom = maxOf(totalLimitBytes, plottedTotal, 1L).toDouble()
    val segments = remember(
        buckets,
        activeGridExternalBytes,
        inactiveGridsBytes,
        sharedAppStorageBytes,
        denom,
        segmentColors,
        cs,
    ) {
        buildList {
            for (stat in buckets) {
                if (stat.bytesUsed > 0L) {
                    add(
                        TrackSegment(
                            fraction = (stat.bytesUsed.toDouble() / denom).toFloat(),
                            color = segmentColors[stat.bucket] ?: cs.primary,
                        ),
                    )
                }
            }
            if (activeGridExternalBytes > 0L) {
                add(
                    TrackSegment(
                        fraction = (activeGridExternalBytes.toDouble() / denom).toFloat(),
                        color = activeGridExternalColor,
                    ),
                )
            }
            if (inactiveGridsBytes > 0L) {
                add(
                    TrackSegment(
                        fraction = (inactiveGridsBytes.toDouble() / denom).toFloat(),
                        color = inactiveGridsColor,
                    ),
                )
            }
            if (sharedAppStorageBytes > 0L) {
                add(
                    TrackSegment(
                        fraction = (sharedAppStorageBytes.toDouble() / denom).toFloat(),
                        color = sharedStorageColor,
                    ),
                )
            }
        }
    }

    val breakdownChartCd = stringResource(
        FeatureSettingsR.string.settings_cache_breakdown_chart_cd,
        AssetCacheManager.formatBytes(plottedTotal),
        AssetCacheManager.formatBytes(totalLimitBytes),
    )
    ThemedStackedTrack(
        segments = segments,
        modifier =
        modifier
            .semantics {
                contentDescription = breakdownChartCd
            }.testTag("settings_cache_stacked_chart"),
        height = 16.dp,
    )
}

@Composable
fun CacheOperationStatusBanner(
    state: CacheOperationState,
    modifier: Modifier = Modifier,
) {
    when (state) {
        CacheOperationState.Idle -> Unit

        is CacheOperationState.Running -> {
            ThemedInlineStatusBanner(
                message = state.label,
                tone = StatusBadgeTone.NEUTRAL,
                icon = null,
                leadingContent = {
                    CrystalLoader(
                        modifier = Modifier
                            .size(16.dp)
                            .testTag("settings_cache_operation_loader"),
                        variant = CrystalLoaderVariant.Inline,
                        contentDescription = null,
                    )
                },
                textStyle = MaterialTheme.typography.bodyMedium,
                liveRegionAnnouncement = state.label,
                modifier = modifier.testTag("settings_cache_operation_banner"),
            )
        }

        is CacheOperationState.Succeeded -> {
            ThemedInlineStatusBanner(
                message = state.message,
                tone = StatusBadgeTone.PRIMARY,
                icon = LinkpointIcons.Status.CheckCircle,
                textStyle = MaterialTheme.typography.bodyMedium,
                liveRegionAnnouncement = state.message,
                modifier = modifier.testTag("settings_cache_operation_banner"),
            )
        }

        is CacheOperationState.Failed -> {
            ThemedInlineStatusBanner(
                message = state.message,
                tone = StatusBadgeTone.ERROR,
                icon = LinkpointIcons.Status.ErrorOutline,
                textStyle = MaterialTheme.typography.bodyMedium,
                liveRegionAnnouncement = state.message,
                modifier = modifier.testTag("settings_cache_operation_banner"),
            )
        }
    }
}

enum class CacheSectionMode {
    ALL,
    PREFS,
    CACHE,
}

fun LazyListScope.storageAndCacheSettingsItems(
    host: ViewerHost,
    mode: CacheSectionMode = CacheSectionMode.ALL,
) {
    val showPrefs = mode != CacheSectionMode.CACHE
    val showCache = mode != CacheSectionMode.PREFS
    item(key = "setting_storage_cache_panel") {
        val overview by host.cacheOverview.collectAsStateWithLifecycle()
        val sessionState by host.session.state.collectAsStateWithLifecycle()
        val isSessionConnected = sessionState != ConnectionState.DISCONNECTED
        val cacheOperationState by host.cacheOperationState.collectAsStateWithLifecycle()
        val isCacheBusy = cacheOperationState is CacheOperationState.Running
        val activeGridLabel by host.activeGridDisplayLabel.collectAsStateWithLifecycle()
        val customGrids by host.customGrids.collectAsStateWithLifecycle()
        val limitMb by host.cacheTotalLimitMb.collectAsStateWithLifecycle()
        val savedPwdCount by host.savedPasswordCount.collectAsStateWithLifecycle()
        val paletteKey by host.palette.collectAsStateWithLifecycle()
        var sliderMb by remember(limitMb) { mutableIntStateOf(limitMb) }
        var confirmClearCurrentGrid by remember { mutableStateOf(false) }
        var confirmClearAllGrids by remember { mutableStateOf(false) }
        var confirmClearPasswords by remember { mutableStateOf(false) }
        var pendingExternalLocation by remember { mutableStateOf<Boolean?>(null) }
        var pendingClearBucket by remember { mutableStateOf<CacheBucket?>(null) }
        var pendingClearGrid by remember { mutableStateOf<GridCacheSummary?>(null) }
        val cs = MaterialTheme.colorScheme
        val lp = LocalLinkpoint.current
        val storageAccent =
            SettingsThemeStyle.sectionAccent(
                SettingsSectionRole.STORAGE,
                Palettes.byKey(paletteKey).family(),
                cs,
                lp,
            )

        LaunchedEffect(Unit) {
            host.refreshCacheOverview()
        }

        val totalLimitBytes = sliderMb.toLong() * AssetCacheManager.BYTES_PER_MIB

        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            ThemedToolPanel(
                title = stringResource(FeatureSettingsR.string.settings_cache_storage_panel_title),
                subtitle =
                if (overview.cachedGridCount > 1 || overview.enforcedGlobalBytesUsed > overview.activeGridBytesUsed) {
                    viewerPluralStringResource(
                        "settings_cache_storage_panel_subtitle_multigrid", "%1\$s (%4\$s) · %2\$s used of %3\$s (%5\$d grid)", "%1\$s (%4\$s) · %2\$s used of %3\$s (%5\$d grids)",
                        overview.cachedGridCount,
                        activeGridLabel,
                        AssetCacheManager.formatBytes(overview.enforcedGlobalBytesUsed),
                        AssetCacheManager.formatMbBudget(sliderMb),
                        AssetCacheManager.formatBytes(overview.activeGridBytesUsed),
                        overview.cachedGridCount,
                    )
                } else {
                    stringResource(
                        FeatureSettingsR.string.settings_cache_storage_panel_subtitle,
                        activeGridLabel,
                        AssetCacheManager.formatBytes(overview.enforcedGlobalBytesUsed),
                        AssetCacheManager.formatMbBudget(sliderMb),
                    )
                },
                accentColor = storageAccent,
                headerActions = {
                    ThemedIconButton(
                        onClick = { host.refreshCacheOverview() },
                        enabled = !isCacheBusy,
                        modifier = Modifier.defaultMinSize(48.dp, 48.dp).testTag("settings_cache_refresh"),
                    ) {
                        Icon(LinkpointIcons.Action.Refresh, contentDescription = stringResource(FeatureSettingsR.string.settings_cache_refresh_stats_cd))
                    }
                },
            ) {
                CacheOperationStatusBanner(state = cacheOperationState)
                if (showCache) {
                    CacheUsageOverviewSection(
                        overview = overview,
                        totalLimitBytes = totalLimitBytes,
                    )
                }
                if (showCache && showPrefs) {
                    ThemedHorizontalDivider()
                }
                if (showPrefs) {
                    CacheBudgetAndLocationControls(
                        host = host,
                        overview = overview,
                        isCacheBusy = isCacheBusy,
                        limitMb = limitMb,
                        sliderMb = sliderMb,
                        onSliderMbChange = { sliderMb = it },
                        onRequestExternalLocation = { pendingExternalLocation = it },
                    )
                }
                if (showCache) {
                    SharedCachePurgeActionRow(
                        enabled = !isCacheBusy,
                        onClearCurrentGrid = { confirmClearCurrentGrid = true },
                        onClearAllGrids = { confirmClearAllGrids = true },
                        clearCurrentGridTestTag = "settings_cache_clear_current_grid",
                        clearAllGridsTestTag = "settings_cache_clear_all",
                    )
                }
            }

            if (showCache && overview.gridEntries.isNotEmpty()) {
                CacheCachedGridsPanel(
                    host = host,
                    overview = overview,
                    storageAccent = storageAccent,
                    isCacheBusy = isCacheBusy,
                    onRequestClearGrid = { pendingClearGrid = it },
                )
            }

            val hasSharedAppStorage =
                overview.sharedExternalBytesUsed > 0L ||
                    overview.sharedExternalContributorBytes.values.any { it > 0L }
            if (showCache && hasSharedAppStorage) {
                CacheSharedAppStoragePanel(
                    overview = overview,
                    storageAccent = storageAccent,
                )
            }

            if (showPrefs) {
                CacheBackgroundMaintenancePanel(
                    host = host,
                    overview = overview,
                    storageAccent = storageAccent,
                    isCacheBusy = isCacheBusy,
                )
            }

            if (showCache) {
                CachePerBucketStoragePanel(
                    host = host,
                    overview = overview,
                    isCacheBusy = isCacheBusy,
                    onRequestClearBucket = { pendingClearBucket = it },
                )
                CacheSavedPasswordsCard(
                    savedPwdCount = savedPwdCount,
                    onRequestClearPasswords = { confirmClearPasswords = true },
                )
            }
        }

        if (confirmClearCurrentGrid) {
            SharedClearCurrentGridDialog(
                activeGridLabel = activeGridLabel,
                reclaimableBytes = overview.activeGridReclaimableBytes,
                onConfirm = {
                    confirmClearCurrentGrid = false
                    host.clearAllCaches()
                },
                onDismiss = { confirmClearCurrentGrid = false },
                isSessionConnected = isSessionConnected,
                onConfirmAndRelog = {
                    confirmClearCurrentGrid = false
                    host.clearCachesAndRelog(clearAllGrids = false)
                },
                confirmTestTag = "settings_cache_clear_current_grid_confirm",
            )
        }

        if (confirmClearAllGrids) {
            SharedClearAllGridsDialog(
                totalReclaimableBytes = overview.clearAllReclaimableBytes,
                onConfirm = {
                    confirmClearAllGrids = false
                    host.clearAllGridCaches()
                },
                onDismiss = { confirmClearAllGrids = false },
                isSessionConnected = isSessionConnected,
                onConfirmAndRelog = {
                    confirmClearAllGrids = false
                    host.clearCachesAndRelog(clearAllGrids = true)
                },
                confirmTestTag = "settings_cache_clear_all_grids_confirm",
            )
        }

        pendingExternalLocation?.let { targetExternal ->
            val targetLabel = stringResource(
                if (targetExternal) {
                    FeatureSettingsR.string.settings_cache_switch_root_target_external
                } else {
                    FeatureSettingsR.string.settings_cache_switch_root_target_internal
                },
            )
            ConfirmDestructiveDialog(
                title = stringResource(FeatureSettingsR.string.settings_cache_confirm_switch_root_title),
                message = stringResource(FeatureSettingsR.string.settings_cache_confirm_switch_root_message, targetLabel),
                confirmLabel = stringResource(FeatureSettingsR.string.settings_cache_confirm_switch_root_action),
                onConfirm = {
                    pendingExternalLocation = null
                    host.setCacheLocationExternal(targetExternal)
                },
                onDismiss = { pendingExternalLocation = null },
                confirmTestTag = "settings_cache_switch_root_confirm",
            )
        }

        pendingClearBucket?.let { bucket ->
            val bucketLabel = stringResource(bucket.labelRes())
            ConfirmDestructiveDialog(
                title = viewerStringResource("settings_cache_confirm_clear_bucket_title", "Clear %1\$s Cache?", bucketLabel),
                message = viewerStringResource("settings_cache_confirm_clear_bucket_message", "Deletes all cached files in %1\$s. Assets will be re-downloaded as needed.", bucketLabel),
                confirmLabel = viewerStringResource("settings_cache_settings_clear", "Clear"),
                onConfirm = {
                    pendingClearBucket = null
                    host.clearCacheBucket(bucket)
                },
                onDismiss = { pendingClearBucket = null },
                confirmTestTag = "settings_cache_clear_bucket_confirm",
            )
        }

        pendingClearGrid?.let { target ->
            val targetLabel = remember(target.gridKey, customGrids) {
                host.resolveGridDisplayLabel(target.gridKey)
            }
            SharedClearGridDialog(
                target = target,
                targetLabel = targetLabel,
                onConfirm = {
                    pendingClearGrid = null
                    host.clearGridCache(target.gridKey)
                },
                onDismiss = { pendingClearGrid = null },
                isSessionConnected = isSessionConnected,
                onConfirmAndRelog = {
                    pendingClearGrid = null
                    host.clearCachesAndRelog(clearAllGrids = false, targetGridKey = target.gridKey)
                },
                confirmTestTag = "settings_cache_clear_grid_confirm",
                dismissTestTag = "settings_cache_clear_grid_dismiss",
            )
        }

        if (confirmClearPasswords) {
            ConfirmDestructiveDialog(
                title = stringResource(FeatureSettingsR.string.settings_cache_settings_clear_saved_passwords),
                message = stringResource(FeatureSettingsR.string.settings_cache_settings_removes_all_saved_encrypted_passwords),
                confirmLabel = stringResource(FeatureSettingsR.string.settings_cache_settings_remove_passwords),
                onConfirm = {
                    confirmClearPasswords = false
                    host.clearAllSavedPasswords()
                },
                onDismiss = { confirmClearPasswords = false },
                confirmTestTag = "settings_clear_saved_passwords_confirm",
            )
        }
    }
}

@Composable
fun sharedContributorLabel(contributorId: String): String = when (contributorId) {
    AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS ->
        stringResource(FeatureSettingsR.string.settings_cache_shared_translation_models_label)

    AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES ->
        stringResource(FeatureSettingsR.string.settings_cache_shared_webview_overhead_label)

    AssetCacheManager.CONTRIBUTOR_FILAMAT_CACHE ->
        stringResource(FeatureSettingsR.string.settings_cache_shared_filamat_cache_label)

    AssetCacheManager.CONTRIBUTOR_OUTFIT_LOOKBOOK ->
        stringResource(FeatureSettingsR.string.settings_cache_shared_outfit_lookbook_label)

    AssetCacheManager.CONTRIBUTOR_BUG_REPORTS ->
        stringResource(FeatureSettingsR.string.settings_cache_shared_bug_reports_label)

    AssetCacheManager.CONTRIBUTOR_CHAT_LOGS ->
        stringResource(FeatureSettingsR.string.settings_cache_shared_chat_logs_label)

    AssetCacheManager.CONTRIBUTOR_APPSEARCH_INDEX ->
        stringResource(FeatureSettingsR.string.settings_cache_shared_appsearch_index_label)

    AssetCacheManager.CONTRIBUTOR_NOTECARD_DRAFTS ->
        stringResource(FeatureSettingsR.string.settings_cache_shared_notecard_drafts_label)

    AssetCacheManager.CONTRIBUTOR_INVENTORY_SNAPSHOTS ->
        stringResource(FeatureSettingsR.string.settings_cache_shared_inventory_snapshots_label)

    AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER ->
        viewerStringResource("settings_cache_shared_group_notice_composer_label", "Group Notice Drafts & Scheduled")

    AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_DIGEST ->
        viewerStringResource("settings_cache_shared_group_notice_digest_label", "Group notice digest")

    AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_THUMBNAILS ->
        viewerStringResource("settings_cache_shared_snapshot_journal_thumbnails_label", "Travel Journal Thumbnails")

    AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_INDEX ->
        viewerStringResource("settings_cache_shared_snapshot_journal_index_label", "Travel Journal Index")

    AssetCacheManager.CONTRIBUTOR_LINDEN_LEDGER ->
        viewerStringResource("settings_cache_shared_linden_ledger_label", "L\$ Transaction Ledger")

    AssetCacheManager.CONTRIBUTOR_OFFLINE_OUTBOX ->
        viewerStringResource("settings_cache_shared_offline_outbox_label", "Offline Outbox Queue")

    AssetCacheManager.CONTRIBUTOR_TRACK_JOURNAL ->
        viewerStringResource("settings_cache_shared_track_journal_label", "Track Journal")

    AssetCacheManager.CONTRIBUTOR_BUILD_STUDIO_PROJECTS ->
        stringResource(FeatureSettingsR.string.settings_cache_shared_build_studio_projects_label)

    AssetCacheManager.CONTRIBUTOR_OFFLINE_STUDIO_PROJECT ->
        stringResource(FeatureSettingsR.string.settings_cache_shared_offline_studio_project_label)

    AssetCacheManager.CONTRIBUTOR_HOP_ITINERARIES ->
        viewerStringResource("settings_cache_shared_hop_itineraries_label", "Hop Itineraries")

    AssetCacheManager.CONTRIBUTOR_RENT_LEASES ->
        viewerStringResource("settings_cache_shared_rent_leases_label", "Rent Leases")

    AssetCacheManager.CONTRIBUTOR_STUDIO_LOCAL_TEXTURES ->
        viewerStringResource("settings_cache_shared_studio_local_textures_label", "Build Studio Local Textures")

    AssetCacheManager.CONTRIBUTOR_STUDIO_BUILD_SYNC ->
        viewerStringResource("settings_cache_shared_studio_build_sync_label", "Build Studio Sync Manifests")

    AssetCacheManager.CONTRIBUTOR_UPDATE_APKS ->
        viewerStringResource("settings_cache_shared_update_apks_label", "App Update Packages")

    AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS ->
        viewerStringResource("settings_cache_shared_exports_label", "Shared Exports")

    AssetCacheManager.CONTRIBUTOR_UI_SOUNDS ->
        viewerStringResource("settings_cache_shared_ui_sounds_label", "UI Sound Cache")

    AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES ->
        viewerStringResource("settings_cache_shared_inbound_shares_label", "Inbound Shared Images")

    AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL ->
        viewerStringResource("settings_cache_shared_bulk_upload_spool_label", "Bulk Upload Staging")

    AssetCacheManager.CONTRIBUTOR_SOUND_STUDIO_CHUNKS ->
        viewerStringResource("settings_cache_shared_sound_studio_chunks_label", "Sound Studio Staging")

    AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP ->
        viewerStringResource("settings_cache_shared_video_clip_temp_label", "Temporary Video Clips")

    AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE ->
        viewerStringResource("settings_cache_shared_collada_export_stage_label", "COLLADA Export Staging")

    AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS ->
        viewerStringResource("settings_cache_shared_spatial_pins_label", "Spatial Pins")

    AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK ->
        viewerStringResource("settings_cache_shared_performance_deck_label", "Performance Deck")

    AssetCacheManager.CONTRIBUTOR_GESTURE_SOUNDBOARD ->
        viewerStringResource("settings_cache_shared_gesture_soundboard_label", "Gesture Soundboard")

    AssetCacheManager.CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS ->
        viewerStringResource("settings_cache_shared_script_dialog_shortcuts_label", "Script Dialog Shortcuts")

    AssetCacheManager.CONTRIBUTOR_SHOPPING_WISHLISTS ->
        viewerStringResource("settings_cache_shared_shopping_wishlists_label", "Shopping Wishlists")

    AssetCacheManager.CONTRIBUTOR_MUTE_LIST_CACHE ->
        viewerStringResource("settings_cache_shared_mute_list_cache_label", "Mute List Cache")

    AssetCacheManager.CONTRIBUTOR_PREFS_USER_BLOBS ->
        viewerStringResource("settings_cache_shared_prefs_user_blobs_label", "User Preference Data")

    AssetCacheManager.CONTRIBUTOR_INVENTORY_SMART_COLLECTIONS ->
        viewerStringResource("settings_cache_shared_inventory_smart_collections_label", "Inventory Smart Collections")

    AssetCacheManager.CONTRIBUTOR_INVENTORY_ITEM_TAGS ->
        viewerStringResource("settings_cache_shared_inventory_item_tags_label", "Inventory Item Tags")

    AssetCacheManager.CONTRIBUTOR_HYPERGRID_PASSPORT ->
        viewerStringResource("settings_cache_shared_hypergrid_passport_label", "Hypergrid Passport")

    else ->
        contributorId
            .split('_', '-')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part ->
                part.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
                }
            }
            .ifBlank { stringResource(FeatureSettingsR.string.settings_cache_shared_unknown_contributor_label) }
}

@Composable
private fun CacheUsageLegendItem(
    label: String,
    bytes: Long,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier.semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        Box(
            modifier =
            Modifier
                .size(10.dp)
                .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                .background(color),
        )
        Text(
            text = "$label: ${AssetCacheManager.formatBytes(bytes)}",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurface,
        )
    }
}

@Composable
private fun CacheUsageOverviewSection(
    overview: CacheOverview,
    totalLimitBytes: Long,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast
    val activeBucketBytes = overview.buckets.sumOf { it.bytesUsed.coerceAtLeast(0L) }
    val activeGridExternalBytes =
        (overview.activeGridBytesUsed.coerceAtLeast(0L) - activeBucketBytes).coerceAtLeast(0L)
    val inactiveGridsBytes =
        (overview.allGridsBytesUsed.coerceAtLeast(0L) - overview.activeGridBytesUsed.coerceAtLeast(0L)).coerceAtLeast(0L)
    val sharedAppStorageBytes = overview.sharedExternalBytesUsed.coerceAtLeast(0L)
    val totalUsedBytes = overview.enforcedGlobalBytesUsed.coerceAtLeast(0L)
    val totalBudgetRatio = if (totalLimitBytes > 0L) {
        (totalUsedBytes.toDouble() / totalLimitBytes.toDouble()).toFloat().coerceIn(0f, 1f)
    } else {
        null
    }
    val totalPercent = ((totalBudgetRatio ?: 0f) * 100f).roundToInt().coerceIn(0, 100)
    CapacitySegmentedMeter(
        ratio = totalBudgetRatio,
        segments = 24,
        isLive = totalBudgetRatio != null,
        height = 10.dp,
        contentDescription = stringResource(FeatureSettingsR.string.settings_cache_max_total_limit_label),
        stateDescription = stringResource(
            FeatureSettingsR.string.offline_grid_cache_gauge_state,
            AssetCacheManager.formatBytes(totalUsedBytes),
            AssetCacheManager.formatBytes(totalLimitBytes.coerceAtLeast(0L)),
            totalPercent,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_cache_total_budget_meter"),
    )
    CacheStackedUsageChart(
        buckets = overview.buckets,
        activeGridExternalBytes = activeGridExternalBytes,
        inactiveGridsBytes = inactiveGridsBytes,
        sharedAppStorageBytes = sharedAppStorageBytes,
        totalUsedBytes = overview.enforcedGlobalBytesUsed,
        totalLimitBytes = totalLimitBytes,
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        for (stat in overview.buckets) {
            CacheUsageLegendItem(
                label = stringResource(stat.bucket.labelRes()),
                bytes = stat.bytesUsed,
                color = bucketAccentColor(stat.bucket, cs, lp.trackFill, highContrast),
            )
        }
        if (activeGridExternalBytes > 0L) {
            CacheUsageLegendItem(
                label = stringResource(FeatureSettingsR.string.settings_cache_chart_active_grid_external_label),
                bytes = activeGridExternalBytes,
                color = activeGridExternalAccentColor(cs, lp.info, lp.trackFill, highContrast),
                modifier = Modifier.testTag("settings_cache_legend_active_grid_external"),
            )
        }
        if (inactiveGridsBytes > 0L) {
            CacheUsageLegendItem(
                label = stringResource(FeatureSettingsR.string.settings_cache_chart_inactive_grids_label),
                bytes = inactiveGridsBytes,
                color = inactiveGridsAccentColor(cs, lp.trackFill, highContrast),
                modifier = Modifier.testTag("settings_cache_legend_inactive_grids"),
            )
        }
        if (sharedAppStorageBytes > 0L) {
            CacheUsageLegendItem(
                label = stringResource(FeatureSettingsR.string.settings_cache_shared_storage_title),
                bytes = sharedAppStorageBytes,
                color = sharedStorageAccentColor(cs, lp.trackFill, highContrast),
                modifier = Modifier.testTag("settings_cache_legend_shared_storage"),
            )
        }
    }
}

@Composable
private fun CacheBudgetAndLocationControls(
    host: ViewerHost,
    overview: CacheOverview,
    isCacheBusy: Boolean,
    limitMb: Int,
    sliderMb: Int,
    onSliderMbChange: (Int) -> Unit,
    onRequestExternalLocation: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    var inputInGb by remember { mutableStateOf(true) }
    var limitInput by remember(limitMb, inputInGb) {
        mutableStateOf(CacheLimitInputCodec.formatForInput(limitMb, inputInGb))
    }
    val parsedInputMb =
        remember(limitInput, inputInGb) {
            CacheLimitInputCodec.parseToMb(limitInput, inputInGb)
        }
    val inputInvalid = limitInput.isNotBlank() && parsedInputMb == null
    val totalLimitBytes = sliderMb.toLong() * AssetCacheManager.BYTES_PER_MIB
    val applyTypedLimit: () -> Unit = {
        parsedInputMb?.let { targetMb ->
            onSliderMbChange(targetMb)
            host.setCacheTotalLimitMb(targetMb)
            limitInput = CacheLimitInputCodec.formatForInput(targetMb, inputInGb)
            keyboard?.hide()
        }
    }

    ThemedAdaptiveKeyValueRow(
        labelWeight = 0.55f,
        valueWeight = 0.45f,
        stackWidthThreshold = 260.dp,
        label = { labelModifier ->
            Text(
                stringResource(
                    FeatureSettingsR.string.settings_cache_settings_max_total_limit,
                    AssetCacheManager.formatMbBudget(sliderMb),
                ),
                style = MaterialTheme.typography.labelMedium,
                modifier = labelModifier,
            )
        },
        value = { valueModifier ->
            Text(
                stringResource(
                    FeatureSettingsR.string.settings_cache_settings_free_space,
                    AssetCacheManager.formatBytes(overview.freeDiskBytes),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = valueModifier,
            )
        },
    )
    if (overview.freeDiskBytes in 1 until totalLimitBytes) {
        Text(
            stringResource(FeatureSettingsR.string.settings_cache_settings_note_configured_cap_exceeds_current),
            style = MaterialTheme.typography.labelSmall,
            color = cs.tertiary,
        )
    }
    SharedCacheBudgetSlider(
        sliderMb = sliderMb,
        onSliderMbChange = { nextMb ->
            onSliderMbChange(nextMb)
            limitInput = CacheLimitInputCodec.formatForInput(nextMb, inputInGb)
        },
        onValueChangeFinished = { host.setCacheTotalLimitMb(sliderMb) },
        sliderTestTag = "settings_cache_budget_slider",
    )
    val limitErrorMessage =
        if (inputInvalid) {
            stringResource(
                if (inputInGb) {
                    FeatureSettingsR.string.settings_cache_limit_error_gb
                } else {
                    FeatureSettingsR.string.settings_cache_limit_error_mb
                },
            )
        } else {
            null
        }
    val cacheLimitField: @Composable (Modifier) -> Unit = { fieldModifier ->
        ThemedTextField(
            value = limitInput,
            onValueChange = { limitInput = it },
            label = {
                Text(
                    if (inputInGb) {
                        stringResource(FeatureSettingsR.string.settings_cache_limit_input_gb)
                    } else {
                        stringResource(FeatureSettingsR.string.settings_cache_limit_input_mb)
                    },
                )
            },
            singleLine = true,
            isError = inputInvalid,
            errorMessage = limitErrorMessage,
            supportingText = {
                Text(
                    limitErrorMessage ?: stringResource(FeatureSettingsR.string.settings_cache_limit_range_hint),
                )
            },
            keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { applyTypedLimit() }),
            modifier = fieldModifier.testTag("settings_cache_limit_input"),
        )
    }
    val gbUnitChip: @Composable () -> Unit = {
        ThemedChip(
            selected = inputInGb,
            onClick = {
                inputInGb = true
                limitInput = CacheLimitInputCodec.formatForInput(sliderMb, true)
            },
            label = { Text(viewerStringResource("settings_cache_unit_gb", "GB")) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("settings_cache_unit_gb"),
        )
    }
    val mbUnitChip: @Composable () -> Unit = {
        ThemedChip(
            selected = !inputInGb,
            onClick = {
                inputInGb = false
                limitInput = CacheLimitInputCodec.formatForInput(sliderMb, false)
            },
            label = { Text(viewerStringResource("settings_cache_unit_mb", "MB")) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("settings_cache_unit_mb"),
        )
    }
    val applyLimitButton: @Composable () -> Unit = {
        ThemedButton(
            onClick = applyTypedLimit,
            enabled = parsedInputMb != null && parsedInputMb != limitMb,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("settings_cache_limit_apply"),
        ) {
            Text(viewerStringResource("settings_cache_settings_apply", "Apply"))
        }
    }
    val fontScale = currentEffectiveFontScale()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val isCompactCacheControls = isCompactActionBarSpace(maxWidth = maxWidth, fontScale = fontScale)
        MovableReflowRowOrColumn(
            useRow = !isCompactCacheControls,
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            rowVerticalAlignment = Alignment.Top,
            primaryRowModifier = { Modifier.weight(1f) },
            secondaryRowModifier = { Modifier },
            primaryColumnModifier = { Modifier.fillMaxWidth() },
            secondaryColumnModifier = { Modifier.fillMaxWidth() },
            primaryContent = cacheLimitField,
            secondaryContent = { actionsModifier ->
                if (isCompactCacheControls) {
                    ThemedFlowActionRow(
                        modifier = actionsModifier,
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 8.dp,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        gbUnitChip()
                        mbUnitChip()
                        applyLimitButton()
                    }
                } else {
                    Column(
                        modifier = actionsModifier,
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                            gbUnitChip()
                            mbUnitChip()
                        }
                        applyLimitButton()
                    }
                }
            },
        )
    }
    FlowRow(
        modifier =
        Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        for (presetMb in CACHE_PRESETS_MB) {
            ThemedChip(
                label = cachePresetLabel(presetMb),
                selected = sliderMb == presetMb,
                role = Role.RadioButton,
                onClick = {
                    onSliderMbChange(presetMb)
                    limitInput = CacheLimitInputCodec.formatForInput(presetMb, inputInGb)
                    host.setCacheTotalLimitMb(presetMb)
                },
                modifier = Modifier.testTag("settings_cache_preset_$presetMb"),
            )
        }
    }
    ThemedHorizontalDivider()
    ThemedSwitchRow(
        title = stringResource(FeatureSettingsR.string.settings_cache_settings_store_caches_in_app_private),
        summary =
        if (!host.hasExternalCacheDir) {
            stringResource(FeatureSettingsR.string.settings_cache_external_unavailable)
        } else if (overview.externalLocation) {
            stringResource(FeatureSettingsR.string.settings_cache_external_enabled)
        } else {
            stringResource(FeatureSettingsR.string.settings_cache_internal_dir)
        },
        checked = overview.externalLocation,
        enabled = host.hasExternalCacheDir && !isCacheBusy,
        onCheckedChange = onRequestExternalLocation,
        leadingContent = {
            Icon(
                imageVector =
                if (overview.externalLocation) {
                    LinkpointIcons.System.SdStorage
                } else {
                    LinkpointIcons.System.StorageCache
                },
                contentDescription = null,
                tint = cs.secondary,
            )
        },
        modifier = Modifier.testTag("settings_cache_external_switch"),
    )
}

@Composable
private fun CacheCachedGridsPanel(
    host: ViewerHost,
    overview: CacheOverview,
    storageAccent: Color,
    isCacheBusy: Boolean,
    onRequestClearGrid: (GridCacheSummary) -> Unit,
) {
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val gridLabels = remember(overview.gridEntries, customGrids) {
        overview.gridEntries.associate { entry ->
            entry.gridKey to host.resolveGridDisplayLabel(entry.gridKey)
        }
    }
    CacheCachedGridsPanelContent(
        overview = overview,
        storageAccent = storageAccent,
        isCacheBusy = isCacheBusy,
        resolveGridDisplayLabel = { gridKey -> gridLabels[gridKey] ?: gridKey },
        onRequestClearGrid = onRequestClearGrid,
    )
}

@Composable
internal fun CacheCachedGridsPanelContent(
    overview: CacheOverview,
    storageAccent: Color,
    isCacheBusy: Boolean,
    resolveGridDisplayLabel: (String) -> String,
    onRequestClearGrid: (GridCacheSummary) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val gridCount = overview.gridEntries.size
    val totalGridBytes = overview.gridEntries.sumOf { it.bytesUsed.coerceAtLeast(0L) }
    val totalReclaimableGridBytes = overview.gridEntries.sumOf { it.reclaimableBytes.coerceAtLeast(0L) }
    ThemedToolPanel(
        title = viewerStringResource("settings_cache_cached_grids_title", "Cached Grids"),
        subtitle = viewerPluralStringResource(
            "settings_cache_cached_grids_subtitle",
            "%1\$s stored across %2\$d grid",
            "%1\$s stored across %2\$d grids",
            gridCount,
            AssetCacheManager.formatBytes(totalGridBytes),
            gridCount,
        ),
        accentColor = storageAccent,
        modifier = Modifier.testTag("settings_cache_cached_grids_panel"),
    ) {
        overview.gridEntries.forEachIndexed { idx, entry ->
            if (idx > 0) {
                ThemedHorizontalDivider()
            }
            val gridLabel = resolveGridDisplayLabel(entry.gridKey)
            val shareRatio = computeCachedGridShareRatio(
                reclaimableBytes = entry.reclaimableBytes,
                totalReclaimableBytes = totalReclaimableGridBytes,
            )
            val barColor = when {
                entry.isActive -> cs.primary
                idx % 2 == 1 -> cs.secondary
                else -> cs.tertiary
            }
            SharedCachedGridRow(
                entry = entry,
                gridLabel = gridLabel,
                shareRatio = shareRatio,
                barColor = barColor,
                clearEnabled = !isCacheBusy && entry.reclaimableBytes > 0L,
                onRequestClearGrid = { onRequestClearGrid(entry) },
                rowTestTag = "settings_cache_grid_row_${entry.gridKey}",
                activeBadgeTestTag = "settings_cache_grid_active_badge_${entry.gridKey}",
                sizeTestTag = "settings_cache_grid_size_${entry.gridKey}",
                preservedTestTag = "settings_cache_grid_preserved_${entry.gridKey}",
                clearButtonTestTag = "settings_cache_clear_grid_${entry.gridKey}",
            )
        }
    }
}

@Composable
private fun CacheSharedAppStoragePanel(
    overview: CacheOverview,
    storageAccent: Color,
) {
    val cs = MaterialTheme.colorScheme
    val sharedRows = overview.sharedExternalContributorBytes.entries
        .filter { (_, bytes) -> bytes > 0L }
        .map { (contributorId, bytes) ->
            Triple(
                contributorId,
                sharedContributorLabel(contributorId),
                bytes,
            )
        }
    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_cache_shared_storage_title),
        subtitle = stringResource(
            FeatureSettingsR.string.settings_cache_shared_storage_subtitle,
            AssetCacheManager.formatBytes(overview.sharedExternalBytesUsed),
        ),
        accentColor = storageAccent,
        modifier = Modifier.testTag("settings_cache_shared_storage_panel"),
    ) {
        sharedRows.forEachIndexed { idx, (contributorId, label, bytes) ->
            if (idx > 0) {
                ThemedHorizontalDivider()
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_cache_shared_row_$contributorId"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = AssetCacheManager.formatBytes(bytes),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("settings_cache_shared_size_$contributorId"),
                )
            }
        }
    }
}

@Composable
private fun CacheBackgroundMaintenancePanel(
    host: ViewerHost,
    overview: CacheOverview,
    storageAccent: Color,
    isCacheBusy: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val autoPurgeEnabled by host.cacheAutoPurgeEnabled.collectAsStateWithLifecycle()
    val minFreeMb by host.cacheMinFreeDiskMb.collectAsStateWithLifecycle()
    val bgTelemetry by host.backgroundCacheTelemetry.collectAsStateWithLifecycle()
    val view = LocalView.current
    val hapticsEnabled = LocalHapticsEnabled.current

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_cache_bg_panel_title),
        subtitle =
        if (autoPurgeEnabled) {
            viewerPluralStringResource(
                "settings_cache_bg_panel_subtitle_active",
                "Disk-threshold auto-purge active · %1\$d avatar asset warmed",
                "Disk-threshold auto-purge active · %1\$d avatar assets warmed",
                bgTelemetry.avatarAssetsPrefetched.toInt(),
                bgTelemetry.avatarAssetsPrefetched,
            )
        } else {
            stringResource(FeatureSettingsR.string.settings_cache_bg_panel_subtitle_paused)
        },
        accentColor = storageAccent,
    ) {
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_cache_settings_automatic_disk_space_purging),
            summary = stringResource(FeatureSettingsR.string.settings_cache_settings_automatically_evicts_older_cached_files),
            checked = autoPurgeEnabled,
            onCheckedChange = { next -> host.setCacheAutoPurgeEnabled(next) },
            modifier = Modifier.testTag("settings_cache_autopurge_switch"),
        )
        ThemedHorizontalDivider()
        Text(
            stringResource(
                FeatureSettingsR.string.settings_cache_settings_minimum_free_disk_space_headroom,
                AssetCacheManager.formatMbBudget(minFreeMb),
            ),
            style = MaterialTheme.typography.labelMedium,
        )
        FlowRow(
            modifier =
            Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            for (presetMb in MIN_FREE_DISK_PRESETS_MB) {
                ThemedChip(
                    label = cachePresetLabel(presetMb),
                    selected = minFreeMb == presetMb,
                    role = Role.RadioButton,
                    onClick = { host.setCacheMinFreeDiskMb(presetMb) },
                    modifier = Modifier.testTag("settings_cache_min_free_$presetMb"),
                )
            }
        }
        ThemedInlineStatusBanner(
            message =
            if (overview.diskPressureActive) {
                stringResource(
                    FeatureSettingsR.string.settings_cache_disk_pressure_low,
                    AssetCacheManager.formatBytes(overview.freeDiskBytes),
                )
            } else {
                stringResource(
                    FeatureSettingsR.string.settings_cache_disk_pressure_healthy,
                    AssetCacheManager.formatBytes(overview.freeDiskBytes),
                )
            },
            tone =
            if (overview.diskPressureActive) {
                StatusBadgeTone.ERROR
            } else {
                StatusBadgeTone.NEUTRAL
            },
            textStyle = MaterialTheme.typography.labelSmall,
            liveRegionMode = LiveRegionMode.Polite,
            modifier = Modifier.testTag("settings_cache_disk_pressure_status"),
        )
        val bgWritesLabel =
            stringResource(FeatureSettingsR.string.settings_cache_bg_writes, bgTelemetry.completedWrites)
        val bgGltfLabel =
            if (bgTelemetry.gltfAssetsCached > 0L) {
                stringResource(FeatureSettingsR.string.settings_cache_bg_gltf_cached, bgTelemetry.gltfAssetsCached)
            } else {
                ""
            }
        val bgQueuedLabel =
            if (bgTelemetry.pendingWrites > 0) {
                viewerPluralStringResource(
                    "settings_cache_bg_queued",
                    "· %1\$d queued",
                    "· %1\$d queued",
                    bgTelemetry.pendingWrites,
                    bgTelemetry.pendingWrites,
                )
            } else {
                ""
            }
        val bgSummary =
            buildString {
                append(bgWritesLabel)
                if (bgTelemetry.bytesWrittenInBackground > 0L) {
                    append(" (${AssetCacheManager.formatBytes(bgTelemetry.bytesWrittenInBackground)})")
                }
                append(bgGltfLabel)
                append(bgQueuedLabel)
            }
        Text(
            text = bgSummary,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("settings_cache_bg_telemetry"),
        )
        if (overview.totalAutoPurgedFiles > 0) {
            Text(
                text =
                viewerPluralStringResource(
                    "settings_cache_settings_auto_purged_older_asset_s",
                    "Auto-purged %1\$d older asset (%2\$s) this session.",
                    "Auto-purged %1\$d older assets (%2\$s) this session.",
                    overview.totalAutoPurgedFiles,
                    overview.totalAutoPurgedFiles,
                    AssetCacheManager.formatBytes(overview.totalAutoPurgedBytes),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.tertiary,
                modifier = Modifier.testTag("settings_cache_purge_history"),
            )
        }
        ThemedButton(
            onClick = {
                LinkpointHaptics.perform(view, HapticEffect.CONFIRM, hapticsEnabled)
                host.runBackgroundCacheMaintenanceNow()
            },
            enabled = !isCacheBusy,
            modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_cache_purge_now"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(LinkpointIcons.Action.ClearList, contentDescription = null)
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(stringResource(FeatureSettingsR.string.settings_cache_settings_purge_older_assets_now))
        }
    }
}

@Composable
private fun CachePerBucketStoragePanel(
    host: ViewerHost,
    overview: CacheOverview,
    isCacheBusy: Boolean,
    onRequestClearBucket: (CacheBucket) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
            ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_cache_buckets_panel_title))
            Text(
                text = stringResource(FeatureSettingsR.string.settings_cache_buckets_panel_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        for (bucketStat in overview.buckets) {
            val bucket = bucketStat.bucket
            val bucketColor = bucketAccentColor(bucket, cs, lp.trackFill, highContrast)
            val bucketRatio =
                if (bucketStat.limitBytes > 0L) {
                    (bucketStat.bytesUsed.toFloat() / bucketStat.limitBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    null
                }
            val bucketLabel = stringResource(bucket.labelRes())
            val bucketDisabledLabel = stringResource(FeatureSettingsR.string.settings_cache_bucket_disabled)
            val bucketItemsLabel =
                if (bucketStat.entryCount > 0) {
                    viewerPluralStringResource(
                        "settings_cache_bucket_items",
                        "· %1\$d item",
                        "· %1\$d items",
                        bucketStat.entryCount,
                        bucketStat.entryCount,
                    )
                } else {
                    ""
                }
            val bucketHitsMissesLabel =
                if (bucketStat.hits + bucketStat.misses > 0L) {
                    viewerPluralStringResource(
                        "settings_cache_bucket_hits_misses",
                        "· %1\$d hit / %2\$d misses",
                        "· %1\$d hits / %2\$d misses",
                        bucketStat.hits.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                        bucketStat.hits,
                        bucketStat.misses,
                    )
                } else {
                    ""
                }
            val statsLine = buildString {
                append(AssetCacheManager.formatBytes(bucketStat.bytesUsed))
                append(" / ")
                append(
                    if (bucketStat.enabled) {
                        AssetCacheManager.formatBytes(bucketStat.limitBytes)
                    } else {
                        bucketDisabledLabel
                    },
                )
                append(bucketItemsLabel)
                append(bucketHitsMissesLabel)
            }
            ThemedToolPanel(
                title = bucketLabel,
                subtitle = stringResource(bucket.descriptionRes()),
                accentColor = bucketColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_cache_bucket_card_${bucket.dirName}"),
            ) {
                CapacitySegmentedMeter(
                    ratio = bucketRatio,
                    segments = 10,
                    isLive = bucketStat.enabled && bucketRatio != null,
                    nominalColor = bucketColor,
                    height = 8.dp,
                    contentDescription = stringResource(FeatureSettingsR.string.settings_cache_bucket_usage_cd, bucketLabel),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_cache_bucket_meter_${bucket.dirName}"),
                )
                Text(
                    statsLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedSwitchRow(
                        title = bucketLabel,
                        checked = bucketStat.enabled,
                        onCheckedChange = { host.setCacheBucketEnabled(bucket, it) },
                        leadingContent = {
                            Box(
                                modifier =
                                Modifier
                                    .size(10.dp)
                                    .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                                    .background(bucketColor),
                            )
                        },
                        modifier =
                        Modifier
                            .weight(1f)
                            .testTag("settings_cache_toggle_${bucket.dirName}"),
                    )
                    ThemedButton(
                        onClick = { onRequestClearBucket(bucket) },
                        enabled = !isCacheBusy,
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("settings_cache_clear_${bucket.dirName}"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(viewerStringResource("settings_cache_settings_clear", "Clear"))
                    }
                }
            }
        }
    }
}

@Composable
private fun CacheSavedPasswordsCard(
    savedPwdCount: Int,
    onRequestClearPasswords: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val subtitle = if (savedPwdCount == 0) {
        stringResource(FeatureSettingsR.string.settings_cache_no_passwords_saved)
    } else {
        viewerPluralStringResource("settings_cache_encrypted_passwords_stored", "%1\$d encrypted account password stored in Android Keystore.", "%1\$d encrypted account passwords stored in Android Keystore.", savedPwdCount, savedPwdCount)
    }
    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_cache_settings_saved_login_passwords_aes_gcm),
        subtitle = subtitle,
        accentColor = cs.error,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_saved_passwords_panel"),
    ) {
        val look = LocalLinkpointLook.current
        val stateTokens = rememberThemedControlStateTokens()
        ThemedButton(
            enabled = savedPwdCount > 0,
            onClick = onRequestClearPasswords,
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = cs.error,
                disabledContentColor = stateTokens.destructiveDisabledContentColor,
            ),
            border = look.borderStroke(
                color = if (savedPwdCount > 0) cs.error else stateTokens.destructiveDisabledBorderColor,
                width = 1.dp,
            ),
            modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_clear_saved_passwords"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(LinkpointIcons.System.LockReset, contentDescription = null)
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(stringResource(FeatureSettingsR.string.settings_cache_settings_clear_all_saved_passwords, savedPwdCount))
        }
    }
}
