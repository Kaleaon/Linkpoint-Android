package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.audio.ActiveSoundInfo
import app.linkpoint.core.audio.SoundExplorerFilter
import app.linkpoint.core.audio.SoundHistoryEntry
import app.linkpoint.core.audio.SoundSourceCategory
import app.linkpoint.core.audio.SoundSourceOverrides
import app.linkpoint.core.audio.filterSoundHistory
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SegmentedMeter
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import app.linkpoint.viewer.ui.components.themedAudioClickable
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

fun formatSoundExplorerTime(
    timestampMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = if (timestampMs <= 0L) {
    "—"
} else {
    runCatching {
        LocaleFormatters.formatLocalizedTime(
            timestampMs = timestampMs,
            zoneId = zoneId,
            locale = locale,
        )
    }.getOrDefault("—")
}

@Composable
fun LiveSpatialMixerSection(
    activeSources: List<ActiveSoundInfo>,
    overrides: SoundSourceOverrides,
    onSetSourceGain: (UUID, Float) -> Unit,
    onToggleSessionMute: (UUID) -> Unit,
    onResetAllOverrides: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val avatarCategoryLabel = stringResource(ViewerResourceBridge.stringResByName("world_sound_explorer_category_avatar", "Avatar"))
    val objectCategoryLabel = stringResource(ViewerResourceBridge.stringResByName("world_sound_explorer_category_object", "Object"))
    val loopingLabel = stringResource(ViewerResourceBridge.stringResByName("world_sound_explorer_looping", "Loop"))
    val oneShotLabel = stringResource(ViewerResourceBridge.stringResByName("world_sound_explorer_one_shot", "One-shot"))
    val loudnessBarLabel = stringResource(ViewerResourceBridge.stringResByName("world_sound_live_mixer_loudness_label", "Live Loudness"))
    val muteSessionLabel = stringResource(ViewerResourceBridge.stringResByName("world_sound_live_mixer_mute_session", "Mute Session"))
    val unmuteSessionLabel = stringResource(ViewerResourceBridge.stringResByName("world_sound_live_mixer_unmute_session", "Unmute Session"))
    val mutedBadgeLabel = stringResource(ViewerResourceBridge.stringResByName("world_sound_live_mixer_muted_badge", "Session muted"))

    var expanded by rememberSaveable {
        mutableStateOf(isSoundControlsSectionDefaultExpanded(SoundControlsSectionIds.LOCAL_3D_LIVE_MIXER))
    }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_sound_live_mixer_title),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        count = activeSources.size,
        hasActiveOverride = overrides.hasOverrides,
        activeBadgeTestTag = "sound_live_mixer_accordion_override_badge",
        modifier = Modifier.testTag("sound_live_mixer_accordion"),
        containerModifier = modifier.testTag("live_spatial_mixer_section"),
    ) {
        if (overrides.hasOverrides) {
            ThemedButton(
                onClick = onResetAllOverrides,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("live_spatial_mixer_reset_all"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_sound_live_mixer_reset_all))
            }
        }

        Text(
            text = stringResource(FeatureWorldToolsR.string.world_sound_live_mixer_session_note),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )

        if (activeSources.isEmpty()) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_sound_live_mixer_empty),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("live_spatial_mixer_empty"),
            )
        } else {
            for (source in activeSources) {
                val sourceKey = source.sourceKey
                val isMuted = overrides.isMuted(sourceKey)
                val effectiveGain = if (isMuted) 0f else overrides.gainFor(sourceKey).coerceIn(0f, 1f)
                val gainPercent = (effectiveGain * 100f).roundToInt().coerceIn(0, 100)
                val categoryText = when (source.sourceCategory) {
                    SoundSourceCategory.AVATAR -> avatarCategoryLabel
                    SoundSourceCategory.OBJECT -> objectCategoryLabel
                }
                val modeText = if (source.looping) loopingLabel else oneShotLabel
                val distanceText = LocaleFormatters.formatMeters(source.distanceMeters.coerceAtLeast(0f), locale = activeLocale)
                val subtitle = if (isMuted) {
                    "$categoryText · $modeText · $distanceText · $mutedBadgeLabel"
                } else {
                    "$categoryText · $modeText · $distanceText"
                }
                val sliderContentDescription = stringResource(
                    ViewerResourceBridge.stringResByName("world_sound_live_mixer_source_volume_cd", "Volume for %1\$s"),
                    source.label,
                )
                val sliderStateDesc = if (isMuted) mutedBadgeLabel else "$gainPercent%"

                ThemedAccordionBodyContainer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_mixer_row_$sourceKey"),
                ) { contentPadding ->
                    val contentCs = MaterialTheme.colorScheme
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(contentPadding),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = source.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isMuted) contentCs.error else contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedIconButton(
                                onClick = { onToggleSessionMute(sourceKey) },
                                // ui-audio-quiet: live mixer mute toggle avoids emitting audio while muting source
                                playInteractionSound = false,
                                modifier = Modifier
                                    .defaultMinSize(48.dp, 48.dp)
                                    .testTag("live_mixer_mute_$sourceKey"),
                            ) {
                                Icon(
                                    imageVector = if (isMuted) {
                                        LinkpointIcons.Media.VolumeMuted
                                    } else {
                                        LinkpointIcons.Media.VolumeOn
                                    },
                                    contentDescription = if (isMuted) {
                                        unmuteSessionLabel
                                    } else {
                                        muteSessionLabel
                                    },
                                    tint = if (isMuted) contentCs.error else contentCs.primary,
                                )
                            }
                        }

                        SegmentedMeter(
                            value = if (isMuted) 0f else source.loudness.coerceIn(0f, 1f) * 100f,
                            min = 0f,
                            max = 100f,
                            segments = 12,
                            isLive = !isMuted,
                            contentDescription = "$loudnessBarLabel: ${(source.loudness.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("live_mixer_meter_$sourceKey"),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("live_mixer_slider_$sourceKey"),
                                contentAlignment = Alignment.Center,
                            ) {
                                ThemedSlider(
                                    value = effectiveGain,
                                    onValueChange = { nextGain -> onSetSourceGain(sourceKey, nextGain) },
                                    valueRange = 0f..1f,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics {
                                            contentDescription = sliderContentDescription
                                            stateDescription = sliderStateDesc
                                        },
                                )
                            }
                            Text(
                                text = "$gainPercent%",
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = if (isMuted) contentCs.error else contentCs.onSurface,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 44.dp)
                                    .testTag("live_mixer_percent_$sourceKey"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SoundExplorerSection(
    entries: List<SoundHistoryEntry>,
    activeChannelCount: Int,
    logPaused: Boolean,
    previewingSoundId: UUID?,
    blacklistedSoundIds: Set<UUID>,
    permanentBlacklistedSoundIds: Set<UUID>,
    selfAvatarId: UUID?,
    onTogglePauseLog: (Boolean) -> Unit,
    onStopAllSounds: () -> Unit,
    onPlayLocally: (UUID) -> Unit,
    onStopLocally: () -> Unit,
    onLookAt: (SoundHistoryEntry) -> Unit,
    onStopSound: (UUID) -> Unit,
    onBlacklistTemporary: (SoundHistoryEntry) -> Unit,
    onBlacklistPermanent: (SoundHistoryEntry) -> Unit,
    onMuteSource: (SoundHistoryEntry) -> Unit,
    onCopySoundUuid: (UUID) -> Unit,
) {
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    var sourceFilter by rememberSaveable { mutableStateOf(SoundExplorerFilter.ALL) }
    var deduplicateRepeated by rememberSaveable { mutableStateOf(false) }
    var expandedEntryId by rememberSaveable { mutableStateOf<Long?>(null) }

    val displayedEntries = remember(entries, sourceFilter, deduplicateRepeated) {
        filterSoundHistory(
            entries = entries,
            filter = sourceFilter,
            deduplicateRepeatedAssets = deduplicateRepeated,
        )
    }

    val density = LocalLinkpointLook.current.densityTokens
    var expanded by rememberSaveable {
        mutableStateOf(isSoundControlsSectionDefaultExpanded(SoundControlsSectionIds.LOCAL_3D_SOUND_EXPLORER))
    }

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_sound_explorer_title),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        count = entries.size,
        hasActiveOverride = logPaused || sourceFilter != SoundExplorerFilter.ALL || deduplicateRepeated,
        activeBadgeTestTag = "sound_explorer_accordion_override_badge",
        modifier = Modifier.testTag("sound_explorer_accordion"),
        containerModifier = Modifier.testTag("sound_explorer_section"),
    ) {
        Text(
            text = pluralStringResource(
                FeatureWorldToolsR.plurals.world_sound_explorer_summary,
                activeChannelCount,
                activeChannelCount,
                entries.size,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("sound_explorer_summary"),
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedChip(
                selected = logPaused,
                onClick = { onTogglePauseLog(!logPaused) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Media.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.world_sound_explorer_pause_log)) },
                modifier = Modifier.testTag("sound_explorer_pause_log"),
            )
            ThemedButton(
                onClick = onStopAllSounds,
                enabled = activeChannelCount > 0,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("sound_explorer_stop_all"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.Stop,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(FeatureWorldToolsR.string.world_sound_explorer_stop_all))
            }
        }

        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedChip(
                selected = sourceFilter == SoundExplorerFilter.ALL,
                onClick = { sourceFilter = SoundExplorerFilter.ALL },
                label = { Text(stringResource(FeatureWorldToolsR.string.world_sound_explorer_filter_all)) },
                modifier = Modifier.testTag("sound_explorer_filter_all"),
            )
            ThemedChip(
                selected = sourceFilter == SoundExplorerFilter.AVATARS,
                onClick = { sourceFilter = SoundExplorerFilter.AVATARS },
                label = { Text(stringResource(ViewerResourceBridge.stringResByName("world_sound_explorer_filter_avatars", "Avatars"))) },
                modifier = Modifier.testTag("sound_explorer_filter_avatars"),
            )
            ThemedChip(
                selected = sourceFilter == SoundExplorerFilter.OBJECTS,
                onClick = { sourceFilter = SoundExplorerFilter.OBJECTS },
                label = { Text(stringResource(FeatureWorldToolsR.string.world_sound_explorer_filter_objects)) },
                modifier = Modifier.testTag("sound_explorer_filter_objects"),
            )
            ThemedChip(
                selected = deduplicateRepeated,
                onClick = { deduplicateRepeated = !deduplicateRepeated },
                label = { Text(stringResource(FeatureWorldToolsR.string.world_sound_explorer_repeated_asset)) },
                modifier = Modifier.testTag("sound_explorer_deduplicate"),
            )
        }

        if (displayedEntries.isEmpty()) {
            Text(
                text = stringResource(
                    if (entries.isEmpty()) {
                        FeatureWorldToolsR.string.world_sound_explorer_empty
                    } else {
                        FeatureWorldToolsR.string.world_sound_explorer_empty_filtered
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("sound_explorer_empty"),
            )
        } else {
            val expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("world_action_accordion_expanded", "Expanded"))
            val collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("world_action_accordion_collapsed", "Collapsed"))
            val expandDetailsLabel = stringResource(ViewerResourceBridge.stringResByName("world_sound_explorer_expand_details", "Expand details"))
            val collapseDetailsLabel = stringResource(ViewerResourceBridge.stringResByName("world_sound_explorer_collapse_details", "Collapse details"))
            for (entry in displayedEntries) {
                val isExpanded = expandedEntryId == entry.id
                val isPreviewing = previewingSoundId == entry.soundId
                val isBlacklisted = entry.soundId in blacklistedSoundIds
                val isPermanentBlacklisted = entry.soundId in permanentBlacklistedSoundIds
                val isValidBlacklistTarget = AssetBlacklistStore.isValidTarget(entry.soundId, selfAvatarId)
                val categoryLabel = stringResource(
                    if (entry.sourceCategory == SoundSourceCategory.AVATAR) {
                        ViewerResourceBridge.stringResByName("world_sound_explorer_category_avatar", "Avatar")
                    } else {
                        ViewerResourceBridge.stringResByName("world_sound_explorer_category_object", "Object")
                    },
                )
                val statusLabel = stringResource(
                    if (entry.active) {
                        FeatureWorldToolsR.string.world_sound_explorer_status_active
                    } else {
                        FeatureWorldToolsR.string.world_sound_explorer_status_finished
                    },
                )
                val playbackTypeLabel = stringResource(
                    if (entry.looping) {
                        ViewerResourceBridge.stringResByName("world_sound_explorer_looping", "Loop")
                    } else {
                        ViewerResourceBridge.stringResByName("world_sound_explorer_one_shot", "One-shot")
                    },
                )
                val blacklistedLabel = stringResource(FeatureWorldToolsR.string.world_sound_explorer_blacklisted)
                val timeLabel = formatSoundExplorerTime(entry.timestampMs, locale = activeLocale)
                val distanceLabel = stringResource(
                    ViewerResourceBridge.stringResByName("world_unit_meters_format", "%1\$s m"),
                    LocaleFormatters.formatDecimal(entry.distanceMeters, decimals = 1, locale = activeLocale),
                )
                val metadataLine = buildString {
                    append(categoryLabel)
                    append(" · ")
                    append(statusLabel)
                    append(" · ")
                    append(playbackTypeLabel)
                    append(" · ")
                    append(distanceLabel)
                    append(" · ")
                    append(timeLabel)
                    if (isBlacklisted) {
                        append(" · ")
                        append(blacklistedLabel)
                    }
                }

                val entryLook = LocalLinkpointLook.current
                val entryCs = MaterialTheme.colorScheme
                val requestedEntryContainerColor = if (isExpanded) {
                    entryCs.themedSurfaceTint(entryCs.surfaceVariant, alpha = 0.45f)
                } else {
                    entryCs.surface
                }
                val resolvedEntryContainerColor = resolveThemedSurfaceContainerColor(
                    look = entryLook,
                    colorScheme = entryCs,
                    role = ThemedSurfaceRole.CARD,
                    containerColor = requestedEntryContainerColor,
                    parentTonalTier = LocalTonalContainerTier.current,
                )
                ThemedAccordionBodyContainer(
                    containerColor = requestedEntryContainerColor,
                    shape = entryLook.tileShape,
                    boxedContentPadding = PaddingValues(0.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) { contentPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(contentPadding),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .themedAudioClickable(
                                    role = Role.Button,
                                    shape = LocalLinkpointLook.current.tileShape,
                                    onClickLabel = if (isExpanded) collapseDetailsLabel else expandDetailsLabel,
                                    sound = UiInteractionSound.SELECTION_TICK,
                                ) {
                                    expandedEntryId = if (isExpanded) null else entry.id
                                }
                                .semantics(mergeDescendants = true) {
                                    stateDescription = if (isExpanded) expandedStateLabel else collapsedStateLabel
                                }
                                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.compactSpacing)
                                .testTag("sound_explorer_row_${entry.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Media.AudioEqualizer,
                                contentDescription = null,
                                tint = if (entry.active) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = entry.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (entry.active) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = metadataLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isBlacklisted) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedIconButton(
                                onClick = {
                                    if (isPreviewing) {
                                        onStopLocally()
                                    } else {
                                        onPlayLocally(entry.soundId)
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(48.dp, 48.dp)
                                    .testTag("sound_explorer_quick_preview_${entry.id}"),
                                // ui-audio-quiet: sound explorer preview button avoids masking the previewed sound
                                playInteractionSound = false,
                            ) {
                                Icon(
                                    imageVector = if (isPreviewing) LinkpointIcons.Media.Stop else LinkpointIcons.Media.Play,
                                    contentDescription = stringResource(
                                        if (isPreviewing) {
                                            FeatureWorldToolsR.string.world_sound_explorer_stop_locally
                                        } else {
                                            FeatureWorldToolsR.string.world_sound_explorer_play_locally
                                        },
                                    ),
                                )
                            }
                        }

                        if (isExpanded) {
                            val expandedHorizontalPadding = resolveThemedCardRuleAwareHorizontalPadding(
                                look = entryLook,
                                defaultHorizontal = density.cardPadding,
                                containerColor = resolvedEntryContainerColor,
                            )
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = expandedHorizontalPadding,
                                        end = expandedHorizontalPadding,
                                        bottom = density.cardPadding,
                                    )
                                    .testTag("sound_explorer_actions_${entry.id}"),
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                ThemedButton(
                                    onClick = {
                                        if (isPreviewing) {
                                            onStopLocally()
                                        } else {
                                            onPlayLocally(entry.soundId)
                                        }
                                    },
                                    checked = isPreviewing,
                                    variant = if (isPreviewing) {
                                        ThemedButtonVariant.PRIMARY
                                    } else {
                                        ThemedButtonVariant.OUTLINED
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag(
                                            if (isPreviewing) {
                                                "sound_explorer_stop_local_${entry.id}"
                                            } else {
                                                "sound_explorer_play_local_${entry.id}"
                                            },
                                        ),
                                    // ui-audio-quiet: sound explorer local play button avoids masking the played sound
                                    playInteractionSound = false,
                                ) {
                                    Icon(
                                        imageVector = if (isPreviewing) LinkpointIcons.Media.Stop else LinkpointIcons.Media.Play,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(
                                        stringResource(
                                            if (isPreviewing) {
                                                FeatureWorldToolsR.string.world_sound_explorer_stop_locally
                                            } else {
                                                FeatureWorldToolsR.string.world_sound_explorer_play_locally
                                            },
                                        ),
                                    )
                                }

                                ThemedButton(
                                    onClick = { onLookAt(entry) },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sound_explorer_look_at_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.World.FocusCamera,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(stringResource(FeatureWorldToolsR.string.world_sound_explorer_look_at))
                                }

                                ThemedButton(
                                    onClick = { onStopSound(entry.soundId) },
                                    enabled = entry.active,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sound_explorer_stop_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Media.Stop,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(stringResource(ViewerResourceBridge.stringResByName("world_sound_explorer_stop", "Stop")))
                                }

                                ThemedButton(
                                    onClick = { onBlacklistTemporary(entry) },
                                    enabled = isValidBlacklistTarget && !isBlacklisted,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sound_explorer_blacklist_temp_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.BlockBan,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(stringResource(FeatureWorldToolsR.string.world_sound_explorer_blacklist_temp))
                                }

                                ThemedButton(
                                    onClick = { onBlacklistPermanent(entry) },
                                    enabled = isValidBlacklistTarget && !isPermanentBlacklisted,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sound_explorer_blacklist_perm_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.BlockBan,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(stringResource(FeatureWorldToolsR.string.world_sound_explorer_blacklist_perm))
                                }

                                val muteTarget = entry.objectId ?: entry.ownerId
                                if (muteTarget != null) {
                                    ThemedButton(
                                        onClick = { onMuteSource(entry) },
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("sound_explorer_mute_source_${entry.id}"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Media.VolumeMuted,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                        Text(stringResource(FeatureWorldToolsR.string.world_sound_explorer_mute_source))
                                    }
                                }

                                ThemedButton(
                                    onClick = { onCopySoundUuid(entry.soundId) },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sound_explorer_copy_uuid_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Copy,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(stringResource(FeatureWorldToolsR.string.world_sound_explorer_copy_uuid))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AudioStreamingCachePanel(
    host: ViewerHost,
    onRequestClearBucket: (CacheBucket) -> Unit,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val overview by host.cacheOverview.collectAsStateWithLifecycle()
    val soundStats = overview.buckets.firstOrNull { it.bucket == CacheBucket.SOUNDS }
    val streamStats = overview.buckets.firstOrNull { it.bucket == CacheBucket.STREAMING }
    LaunchedEffect(Unit) { host.refreshCacheOverview() }
    ThemedToolPanel(
        title = stringResource(FeatureWorldToolsR.string.world_sound_disk_caches_panel_title),
        subtitle = stringResource(
            FeatureWorldToolsR.string.world_sound_disk_caches_panel_subtitle,
            AssetCacheManager.formatBytes(overview.totalLimitBytes),
        ),
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
    ) {
        Text(
            stringResource(
                FeatureWorldToolsR.string.world_sound_local_sounds,
                AssetCacheManager.formatBytes(soundStats?.bytesUsed ?: 0L),
                AssetCacheManager.formatBytes(soundStats?.limitBytes ?: 0L),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            stringResource(
                FeatureWorldToolsR.string.world_sound_streaming_media,
                AssetCacheManager.formatBytes(streamStats?.bytesUsed ?: 0L),
                AssetCacheManager.formatBytes(streamStats?.limitBytes ?: 0L),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        ThemedFlowActionRow {
            ThemedButton(
                onClick = { onRequestClearBucket(CacheBucket.SOUNDS) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("sound_clear_sounds_cache"),
                variant = ThemedButtonVariant.OUTLINED,
            ) { Text(stringResource(FeatureWorldToolsR.string.world_sound_clear_sounds)) }
            ThemedButton(
                onClick = { onRequestClearBucket(CacheBucket.STREAMING) },
                modifier =
                Modifier
                    .defaultMinSize(
                        minHeight = 48.dp,
                    ).testTag("sound_clear_streaming_cache"),
                variant = ThemedButtonVariant.OUTLINED,
            ) { Text(stringResource(FeatureWorldToolsR.string.world_sound_clear_streams)) }
        }
    }
}
