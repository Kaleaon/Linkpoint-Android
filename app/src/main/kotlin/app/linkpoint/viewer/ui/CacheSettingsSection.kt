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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.SdStorage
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.BucketStats
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.CacheOverview
import app.linkpoint.core.cache.GridCacheSummary
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.CacheOperationState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.clearAllSavedPasswords
import app.linkpoint.viewer.data.savedPasswordCount
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LocalHapticsEnabled
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableReflowRowOrColumn
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStackedTrack
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.TrackSegment
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import java.util.Locale
import kotlin.math.roundToInt

private val CACHE_PRESETS_MB = listOf(512, 2048, 10240, 25600, 51200, 102400)

private val MIN_FREE_DISK_PRESETS_MB = listOf(256, 512, 1024, 2048)

@Composable
private fun cachePresetLabel(presetMb: Int): String = if (presetMb >= 1024 && presetMb % 1024 == 0) {
    stringResource(R.string.settings_cache_size_gb, presetMb / 1024)
} else {
    stringResource(R.string.settings_cache_size_mb, presetMb)
}

internal object CacheLimitInputCodec {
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
): Color = when (bucket) {
    CacheBucket.SOUNDS -> cs.primary
    CacheBucket.STREAMING -> cs.secondary
    CacheBucket.TEXTURES -> cs.tertiary
    CacheBucket.MESHES_ASSETS -> cs.primary.copy(alpha = 0.55f)
    CacheBucket.GLTF_ASSETS -> cs.tertiary.copy(alpha = 0.72f)
    CacheBucket.DOWNLOADS -> cs.secondary.copy(alpha = 0.55f)
}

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
    val segmentColors =
        remember(cs) {
            CacheBucket.entries.associateWith { bucketAccentColor(it, cs) }
        }
    val activeGridExternalColor = cs.inversePrimary
    val inactiveGridsColor = cs.outline
    val sharedStorageColor = cs.onSurfaceVariant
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
        R.string.settings_cache_breakdown_chart_cd,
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
internal fun CacheOperationStatusBanner(
    state: CacheOperationState,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    when (state) {
        CacheOperationState.Idle -> Unit

        is CacheOperationState.Running -> {
            ThemedSurface(
                modifier = modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus(state.label, mergeDescendants = true)
                    .testTag("settings_cache_operation_banner"),
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerHigh,
                borderColor = cs.outlineVariant,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    CrystalLoader(
                        modifier = Modifier
                            .size(16.dp)
                            .testTag("settings_cache_operation_loader"),
                        variant = CrystalLoaderVariant.Inline,
                        contentDescription = null,
                    )
                    Text(
                        text = state.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        is CacheOperationState.Succeeded -> {
            ThemedSurface(
                modifier = modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus(state.message, mergeDescendants = true)
                    .testTag("settings_cache_operation_banner"),
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerHigh,
                borderColor = cs.primary,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.CheckCircle,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.primary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        is CacheOperationState.Failed -> {
            ThemedSurface(
                modifier = modifier
                    .fillMaxWidth()
                    .linkpointAssertiveAlert(state.message, mergeDescendants = true)
                    .testTag("settings_cache_operation_banner"),
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerHigh,
                borderColor = cs.error,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.ErrorOutline,
                        contentDescription = null,
                        tint = cs.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.error,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

internal enum class CacheSectionMode {
    ALL,
    PREFS,
    CACHE,
}

internal fun LazyListScope.storageAndCacheSettingsItems(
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
                title = stringResource(R.string.settings_cache_storage_panel_title),
                subtitle =
                if (overview.cachedGridCount > 1 || overview.enforcedGlobalBytesUsed > overview.activeGridBytesUsed) {
                    pluralStringResource(
                        R.plurals.settings_cache_storage_panel_subtitle_multigrid,
                        overview.cachedGridCount,
                        activeGridLabel,
                        AssetCacheManager.formatBytes(overview.enforcedGlobalBytesUsed),
                        AssetCacheManager.formatMbBudget(sliderMb),
                        AssetCacheManager.formatBytes(overview.activeGridBytesUsed),
                        overview.cachedGridCount,
                    )
                } else {
                    stringResource(
                        R.string.settings_cache_storage_panel_subtitle,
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
                        Icon(LinkpointIcons.Action.Refresh, contentDescription = stringResource(R.string.settings_cache_refresh_stats_cd))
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
                    R.string.settings_cache_switch_root_target_external
                } else {
                    R.string.settings_cache_switch_root_target_internal
                },
            )
            ConfirmDestructiveDialog(
                title = stringResource(R.string.settings_cache_confirm_switch_root_title),
                message = stringResource(R.string.settings_cache_confirm_switch_root_message, targetLabel),
                confirmLabel = stringResource(R.string.settings_cache_confirm_switch_root_action),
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
                title = stringResource(R.string.settings_cache_confirm_clear_bucket_title, bucketLabel),
                message = stringResource(R.string.settings_cache_confirm_clear_bucket_message, bucketLabel),
                confirmLabel = stringResource(R.string.settings_cache_settings_clear),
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
                title = stringResource(R.string.settings_cache_settings_clear_saved_passwords),
                message = stringResource(R.string.settings_cache_settings_removes_all_saved_encrypted_passwords),
                confirmLabel = stringResource(R.string.settings_cache_settings_remove_passwords),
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
internal fun sharedContributorLabel(contributorId: String): String = when (contributorId) {
    AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS ->
        stringResource(R.string.settings_cache_shared_translation_models_label)

    AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES ->
        stringResource(R.string.settings_cache_shared_webview_overhead_label)

    AssetCacheManager.CONTRIBUTOR_FILAMAT_CACHE ->
        stringResource(R.string.settings_cache_shared_filamat_cache_label)

    AssetCacheManager.CONTRIBUTOR_OUTFIT_LOOKBOOK ->
        stringResource(R.string.settings_cache_shared_outfit_lookbook_label)

    AssetCacheManager.CONTRIBUTOR_BUG_REPORTS ->
        stringResource(R.string.settings_cache_shared_bug_reports_label)

    AssetCacheManager.CONTRIBUTOR_CHAT_LOGS ->
        stringResource(R.string.settings_cache_shared_chat_logs_label)

    AssetCacheManager.CONTRIBUTOR_APPSEARCH_INDEX ->
        stringResource(R.string.settings_cache_shared_appsearch_index_label)

    AssetCacheManager.CONTRIBUTOR_NOTECARD_DRAFTS ->
        stringResource(R.string.settings_cache_shared_notecard_drafts_label)

    AssetCacheManager.CONTRIBUTOR_INVENTORY_SNAPSHOTS ->
        stringResource(R.string.settings_cache_shared_inventory_snapshots_label)

    AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_DIGEST ->
        stringResource(R.string.settings_cache_shared_group_notice_digest_label)

    AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_THUMBNAILS ->
        stringResource(R.string.settings_cache_shared_snapshot_journal_thumbnails_label)

    AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_INDEX ->
        stringResource(R.string.settings_cache_shared_snapshot_journal_index_label)

    AssetCacheManager.CONTRIBUTOR_LINDEN_LEDGER ->
        stringResource(R.string.settings_cache_shared_linden_ledger_label)

    AssetCacheManager.CONTRIBUTOR_OFFLINE_OUTBOX ->
        stringResource(R.string.settings_cache_shared_offline_outbox_label)

    AssetCacheManager.CONTRIBUTOR_TRACK_JOURNAL ->
        stringResource(R.string.settings_cache_shared_track_journal_label)

    AssetCacheManager.CONTRIBUTOR_BUILD_STUDIO_PROJECTS ->
        stringResource(R.string.settings_cache_shared_build_studio_projects_label)

    AssetCacheManager.CONTRIBUTOR_OFFLINE_STUDIO_PROJECT ->
        stringResource(R.string.settings_cache_shared_offline_studio_project_label)

    AssetCacheManager.CONTRIBUTOR_HOP_ITINERARIES ->
        stringResource(R.string.settings_cache_shared_hop_itineraries_label)

    AssetCacheManager.CONTRIBUTOR_RENT_LEASES ->
        stringResource(R.string.settings_cache_shared_rent_leases_label)

    AssetCacheManager.CONTRIBUTOR_STUDIO_LOCAL_TEXTURES ->
        stringResource(R.string.settings_cache_shared_studio_local_textures_label)

    AssetCacheManager.CONTRIBUTOR_STUDIO_BUILD_SYNC ->
        stringResource(R.string.settings_cache_shared_studio_build_sync_label)

    AssetCacheManager.CONTRIBUTOR_UPDATE_APKS ->
        stringResource(R.string.settings_cache_shared_update_apks_label)

    AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS ->
        stringResource(R.string.settings_cache_shared_exports_label)

    AssetCacheManager.CONTRIBUTOR_UI_SOUNDS ->
        stringResource(R.string.settings_cache_shared_ui_sounds_label)

    AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES ->
        stringResource(R.string.settings_cache_shared_inbound_shares_label)

    AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL ->
        stringResource(R.string.settings_cache_shared_bulk_upload_spool_label)

    AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP ->
        stringResource(R.string.settings_cache_shared_video_clip_temp_label)

    AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE ->
        stringResource(R.string.settings_cache_shared_collada_export_stage_label)

    AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS ->
        stringResource(R.string.settings_cache_shared_spatial_pins_label)

    AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK ->
        stringResource(R.string.settings_cache_shared_performance_deck_label)

    AssetCacheManager.CONTRIBUTOR_GESTURE_SOUNDBOARD ->
        stringResource(R.string.settings_cache_shared_gesture_soundboard_label)

    AssetCacheManager.CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS ->
        stringResource(R.string.settings_cache_shared_script_dialog_shortcuts_label)

    AssetCacheManager.CONTRIBUTOR_SHOPPING_WISHLISTS ->
        stringResource(R.string.settings_cache_shared_shopping_wishlists_label)

    AssetCacheManager.CONTRIBUTOR_MUTE_LIST_CACHE ->
        stringResource(R.string.settings_cache_shared_mute_list_cache_label)

    AssetCacheManager.CONTRIBUTOR_PREFS_USER_BLOBS ->
        stringResource(R.string.settings_cache_shared_prefs_user_blobs_label)

    else ->
        contributorId
            .split('_', '-')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part ->
                part.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
                }
            }
            .ifBlank { stringResource(R.string.settings_cache_shared_unknown_contributor_label) }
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
    val activeBucketBytes = overview.buckets.sumOf { it.bytesUsed.coerceAtLeast(0L) }
    val activeGridExternalBytes =
        (overview.activeGridBytesUsed.coerceAtLeast(0L) - activeBucketBytes).coerceAtLeast(0L)
    val inactiveGridsBytes =
        (overview.allGridsBytesUsed.coerceAtLeast(0L) - overview.activeGridBytesUsed.coerceAtLeast(0L)).coerceAtLeast(0L)
    val sharedAppStorageBytes = overview.sharedExternalBytesUsed.coerceAtLeast(0L)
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
                color = bucketAccentColor(stat.bucket, cs),
            )
        }
        if (activeGridExternalBytes > 0L) {
            CacheUsageLegendItem(
                label = stringResource(R.string.settings_cache_chart_active_grid_external_label),
                bytes = activeGridExternalBytes,
                color = cs.inversePrimary,
                modifier = Modifier.testTag("settings_cache_legend_active_grid_external"),
            )
        }
        if (inactiveGridsBytes > 0L) {
            CacheUsageLegendItem(
                label = stringResource(R.string.settings_cache_chart_inactive_grids_label),
                bytes = inactiveGridsBytes,
                color = cs.outline,
                modifier = Modifier.testTag("settings_cache_legend_inactive_grids"),
            )
        }
        if (sharedAppStorageBytes > 0L) {
            CacheUsageLegendItem(
                label = stringResource(R.string.settings_cache_shared_storage_title),
                bytes = sharedAppStorageBytes,
                color = cs.onSurfaceVariant,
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

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            stringResource(
                R.string.settings_cache_settings_max_total_limit,
                AssetCacheManager.formatMbBudget(sliderMb),
            ),
            style = MaterialTheme.typography.labelMedium,
        )
        Text(
            stringResource(
                R.string.settings_cache_settings_free_space,
                AssetCacheManager.formatBytes(overview.freeDiskBytes),
            ),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
    if (overview.freeDiskBytes in 1 until totalLimitBytes) {
        Text(
            stringResource(R.string.settings_cache_settings_note_configured_cap_exceeds_current),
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
                    R.string.settings_cache_limit_error_gb
                } else {
                    R.string.settings_cache_limit_error_mb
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
                        stringResource(R.string.settings_cache_limit_input_gb)
                    } else {
                        stringResource(R.string.settings_cache_limit_input_mb)
                    },
                )
            },
            singleLine = true,
            isError = inputInvalid,
            errorMessage = limitErrorMessage,
            supportingText = {
                Text(
                    limitErrorMessage ?: stringResource(R.string.settings_cache_limit_range_hint),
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
            label = { Text(stringResource(R.string.settings_cache_unit_gb)) },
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
            label = { Text(stringResource(R.string.settings_cache_unit_mb)) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("settings_cache_unit_mb"),
        )
    }
    val applyLimitButton: @Composable () -> Unit = {
        ThemedButton(
            onClick = applyTypedLimit,
            enabled = parsedInputMb != null && parsedInputMb != limitMb,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("settings_cache_limit_apply"),
        ) {
            Text(stringResource(R.string.settings_cache_settings_apply))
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
        title = stringResource(R.string.settings_cache_settings_store_caches_in_app_private),
        summary =
        if (!host.hasExternalCacheDir) {
            stringResource(R.string.settings_cache_external_unavailable)
        } else if (overview.externalLocation) {
            stringResource(R.string.settings_cache_external_enabled)
        } else {
            stringResource(R.string.settings_cache_internal_dir)
        },
        checked = overview.externalLocation,
        enabled = host.hasExternalCacheDir && !isCacheBusy,
        onCheckedChange = onRequestExternalLocation,
        leadingContent = {
            Icon(
                imageVector =
                if (overview.externalLocation) {
                    Icons.Filled.SdStorage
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
    val cs = MaterialTheme.colorScheme
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val gridCount = overview.gridEntries.size
    val totalGridBytes = overview.gridEntries.sumOf { it.bytesUsed.coerceAtLeast(0L) }
    val totalReclaimableGridBytes = overview.gridEntries.sumOf { it.reclaimableBytes.coerceAtLeast(0L) }
    ThemedToolPanel(
        title = stringResource(R.string.settings_cache_cached_grids_title),
        subtitle = pluralStringResource(
            R.plurals.settings_cache_cached_grids_subtitle,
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
            val gridLabel = remember(entry.gridKey, customGrids) {
                host.resolveGridDisplayLabel(entry.gridKey)
            }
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
                clearEnabled = !isCacheBusy,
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
        title = stringResource(R.string.settings_cache_shared_storage_title),
        subtitle = stringResource(
            R.string.settings_cache_shared_storage_subtitle,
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
        title = stringResource(R.string.settings_cache_bg_panel_title),
        subtitle =
        if (autoPurgeEnabled) {
            pluralStringResource(
                R.plurals.settings_cache_bg_panel_subtitle_active,
                bgTelemetry.avatarAssetsPrefetched.toInt(),
                bgTelemetry.avatarAssetsPrefetched,
            )
        } else {
            stringResource(R.string.settings_cache_bg_panel_subtitle_paused)
        },
        accentColor = storageAccent,
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.settings_cache_settings_automatic_disk_space_purging),
            summary = stringResource(R.string.settings_cache_settings_automatically_evicts_older_cached_files),
            checked = autoPurgeEnabled,
            onCheckedChange = { next -> host.setCacheAutoPurgeEnabled(next) },
            modifier = Modifier.testTag("settings_cache_autopurge_switch"),
        )
        ThemedHorizontalDivider()
        Text(
            stringResource(
                R.string.settings_cache_settings_minimum_free_disk_space_headroom,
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
                    R.string.settings_cache_disk_pressure_low,
                    AssetCacheManager.formatBytes(overview.freeDiskBytes),
                )
            } else {
                stringResource(
                    R.string.settings_cache_disk_pressure_healthy,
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
            stringResource(R.string.settings_cache_bg_writes, bgTelemetry.completedWrites)
        val bgGltfLabel =
            if (bgTelemetry.gltfAssetsCached > 0L) {
                stringResource(R.string.settings_cache_bg_gltf_cached, bgTelemetry.gltfAssetsCached)
            } else {
                ""
            }
        val bgQueuedLabel =
            if (bgTelemetry.pendingWrites > 0) {
                pluralStringResource(
                    R.plurals.settings_cache_bg_queued,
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
                pluralStringResource(
                    R.plurals.settings_cache_settings_auto_purged_older_asset_s,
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
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.settings_cache_settings_purge_older_assets_now))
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
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
            ThemedSectionTitle(stringResource(R.string.settings_cache_buckets_panel_title))
            Text(
                text = stringResource(R.string.settings_cache_buckets_panel_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        for (bucketStat in overview.buckets) {
            val bucket = bucketStat.bucket
            val bucketColor = bucketAccentColor(bucket, cs)
            val bucketRatio =
                if (bucketStat.limitBytes > 0L) {
                    (bucketStat.bytesUsed.toFloat() / bucketStat.limitBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
            val bucketLabel = stringResource(bucket.labelRes())
            val bucketDisabledLabel = stringResource(R.string.settings_cache_bucket_disabled)
            val bucketItemsLabel =
                if (bucketStat.entryCount > 0) {
                    pluralStringResource(
                        R.plurals.settings_cache_bucket_items,
                        bucketStat.entryCount,
                        bucketStat.entryCount,
                    )
                } else {
                    ""
                }
            val bucketHitsMissesLabel =
                if (bucketStat.hits + bucketStat.misses > 0L) {
                    pluralStringResource(
                        R.plurals.settings_cache_bucket_hits_misses,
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
                ThemedLinearTrack(
                    progress = bucketRatio,
                    fillColor = bucketColor,
                    height = 6.dp,
                    contentDescription = stringResource(R.string.settings_cache_bucket_usage_cd, bucketLabel),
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
                        Text(stringResource(R.string.settings_cache_settings_clear))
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
        stringResource(R.string.settings_cache_no_passwords_saved)
    } else {
        pluralStringResource(R.plurals.settings_cache_encrypted_passwords_stored, savedPwdCount, savedPwdCount)
    }
    ThemedToolPanel(
        title = stringResource(R.string.settings_cache_settings_saved_login_passwords_aes_gcm),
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
            Icon(Icons.Filled.LockReset, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.settings_cache_settings_clear_all_saved_passwords, savedPwdCount))
        }
    }
}
