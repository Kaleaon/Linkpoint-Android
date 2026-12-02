package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlin.math.pow
import kotlin.math.roundToInt

private val CACHE_PRESETS_MB = listOf(
    512 to "512 MB",
    2048 to "2 GB",
    10240 to "10 GB",
    25600 to "25 GB",
    51200 to "50 GB",
    102400 to "100 GB",
)

private const val SLIDER_CURVE = 2.2

private fun mbToSliderPosition(mb: Int): Float {
    val min = AssetCacheManager.MIN_TOTAL_CACHE_MB.toDouble()
    val max = AssetCacheManager.MAX_TOTAL_CACHE_MB.toDouble()
    val norm = ((mb.toDouble() - min) / (max - min)).coerceIn(0.0, 1.0)
    return norm.pow(1.0 / SLIDER_CURVE).toFloat()
}

private fun sliderPositionToMb(pos: Float): Int {
    val min = AssetCacheManager.MIN_TOTAL_CACHE_MB.toDouble()
    val max = AssetCacheManager.MAX_TOTAL_CACHE_MB.toDouble()
    val curved = pos.toDouble().coerceIn(0.0, 1.0).pow(SLIDER_CURVE)
    val raw = min + curved * (max - min)
    // Snap cleanly to 64 MB steps below 4 GB and 512 MB steps above 4 GB (with 102400 exact top).
    val step = if (raw < 4096.0) 64.0 else 512.0
    return ((raw / step).roundToInt() * step.toInt())
        .coerceIn(AssetCacheManager.MIN_TOTAL_CACHE_MB, AssetCacheManager.MAX_TOTAL_CACHE_MB)
}

@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.storageAndCacheSettingsItems(host: ViewerHost) {
    item(key = "divider_storage_caches") {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
    item(key = "header_storage_caches") {
        Text(
            "Storage, Caches (Up to 100 GB) & Credentials",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    item(key = "setting_storage_cache_panel") {
        val overview by host.cacheOverview.collectAsState()
        val limitMb by host.cacheTotalLimitMb.collectAsState()
        val savedPwdCount by host.savedPasswordCount.collectAsState()
        var sliderMb by remember(limitMb) { mutableStateOf(limitMb) }
        var confirmClearAll by remember { mutableStateOf(false) }
        var confirmClearPasswords by remember { mutableStateOf(false) }
        val cs = MaterialTheme.colorScheme

        LaunchedEffect(Unit) {
            host.refreshCacheOverview()
        }

        val totalLimitBytes = sliderMb.toLong() * AssetCacheManager.BYTES_PER_MIB
        val ratio = if (overview.totalLimitBytes > 0L) {
            (overview.totalBytesUsed.toFloat() / overview.totalLimitBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ThemedToolPanel(
                title = "Cache Budget & Location",
                subtitle = "${AssetCacheManager.formatBytes(overview.totalBytesUsed)} used of ${AssetCacheManager.formatMbBudget(sliderMb)}",
                accentColor = cs.primary,
                headerActions = {
                    IconButton(
                        onClick = { host.refreshCacheOverview() },
                        modifier = Modifier.defaultMinSize(48.dp, 48.dp).testTag("settings_cache_refresh"),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh cache stats")
                    }
                },
            ) {
                LinearProgressIndicator(
                    progress = { ratio },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Max Total: ${AssetCacheManager.formatMbBudget(sliderMb)} (up to 100 GB)",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        "Free space: ${AssetCacheManager.formatBytes(overview.freeDiskBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                if (overview.freeDiskBytes in 1 until totalLimitBytes) {
                    Text(
                        "Note: Configured cap exceeds current free space — LRU eviction trims caches automatically to keep space safe.",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.tertiary,
                    )
                }
                Slider(
                    value = mbToSliderPosition(sliderMb),
                    onValueChange = { pos -> sliderMb = sliderPositionToMb(pos) },
                    onValueChangeFinished = { host.setCacheTotalLimitMb(sliderMb) },
                    modifier = Modifier.testTag("settings_cache_budget_slider"),
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for ((presetMb, label) in CACHE_PRESETS_MB) {
                        ThemedHudChip(
                            label = label,
                            active = sliderMb == presetMb,
                            onClick = {
                                sliderMb = presetMb
                                host.setCacheTotalLimitMb(presetMb)
                            },
                            modifier = Modifier.testTag("settings_cache_preset_${presetMb}"),
                        )
                    }
                }
                HorizontalDivider(color = cs.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (overview.externalLocation) Icons.Filled.SdStorage else Icons.Filled.Storage,
                        contentDescription = null,
                        tint = cs.secondary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Store Caches in App-Private External Storage")
                        Text(
                            if (!host.hasExternalCacheDir) {
                                "Unavailable on this device — using internal app cache"
                            } else if (overview.externalLocation) {
                                "App-private external cache (no storage permission required)"
                            } else {
                                "Internal app cache directory"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = overview.externalLocation,
                        enabled = host.hasExternalCacheDir,
                        onCheckedChange = { host.setCacheLocationExternal(it) },
                        modifier = Modifier.testTag("settings_cache_external_switch"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { confirmClearAll = true },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("settings_cache_clear_all"),
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Clear All Caches")
                    }
                }
            }

            ThemedToolPanel(
                title = "Cache Buckets",
                subtitle = "Local sounds, streaming media, textures, meshes & downloads",
                accentColor = cs.secondary,
            ) {
                for ((idx, bucketStat) in overview.buckets.withIndex()) {
                    if (idx > 0) HorizontalDivider(color = cs.outlineVariant)
                    val bucket = bucketStat.bucket
                    val bucketRatio = if (bucketStat.limitBytes > 0L) {
                        (bucketStat.bytesUsed.toFloat() / bucketStat.limitBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Switch(
                                checked = bucketStat.enabled,
                                onCheckedChange = { host.setCacheBucketEnabled(bucket, it) },
                                modifier = Modifier.testTag("settings_cache_toggle_${bucket.dirName}"),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(bucket.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    bucket.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            TextButton(
                                onClick = { host.clearCacheBucket(bucket) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("settings_cache_clear_${bucket.dirName}"),
                            ) {
                                Text("Clear")
                            }
                        }
                        LinearProgressIndicator(
                            progress = { bucketRatio },
                            modifier = Modifier.fillMaxWidth().height(4.dp),
                        )
                        val statsLine = buildString {
                            append(AssetCacheManager.formatBytes(bucketStat.bytesUsed))
                            append(" / ")
                            append(
                                if (bucketStat.enabled) AssetCacheManager.formatBytes(bucketStat.limitBytes)
                                else "Disabled",
                            )
                            if (bucketStat.entryCount > 0) {
                                append(" · ${bucketStat.entryCount} items")
                            }
                            val totalLookups = bucketStat.hits + bucketStat.misses
                            if (totalLookups > 0L) {
                                append(" · ${bucketStat.hits} hits / ${bucketStat.misses} misses")
                            }
                        }
                        Text(
                            statsLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = cs.surfaceContainerLow,
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Saved Login Passwords (AES-GCM Keystore)", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (savedPwdCount == 0) {
                            "No passwords saved on this device. You can opt in per account on the login screen."
                        } else {
                            "$savedPwdCount encrypted account password(s) stored in Android Keystore."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    OutlinedButton(
                        enabled = savedPwdCount > 0,
                        onClick = { confirmClearPasswords = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("settings_clear_saved_passwords"),
                    ) {
                        Icon(Icons.Filled.LockReset, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Clear All Saved Passwords ($savedPwdCount)")
                    }
                }
            }
        }

        if (confirmClearAll) {
            AlertDialog(
                onDismissRequest = { confirmClearAll = false },
                title = { Text("Clear all caches?") },
                text = { Text("This deletes cached local sounds, streaming segments, textures, meshes, animations, and downloads (${AssetCacheManager.formatBytes(overview.totalBytesUsed)}).") },
                confirmButton = {
                    Button(onClick = {
                        confirmClearAll = false
                        host.clearAllCaches()
                    }) { Text("Clear All") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClearAll = false }) { Text("Cancel") }
                },
            )
        }

        if (confirmClearPasswords) {
            AlertDialog(
                onDismissRequest = { confirmClearPasswords = false },
                title = { Text("Clear saved passwords?") },
                text = { Text("Removes all saved encrypted passwords from this device. You will need to re-enter your password next time you sign in.") },
                confirmButton = {
                    Button(onClick = {
                        confirmClearPasswords = false
                        host.clearAllSavedPasswords()
                    }) { Text("Remove Passwords") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClearPasswords = false }) { Text("Cancel") }
                },
            )
        }
    }
}
