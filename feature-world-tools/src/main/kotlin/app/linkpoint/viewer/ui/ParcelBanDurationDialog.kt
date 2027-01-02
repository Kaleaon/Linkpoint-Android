package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveTileGrid
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateDefaults
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

const val PARCEL_BAN_MIN_HOURS = 1
const val PARCEL_BAN_MAX_HOURS = 8766
const val PARCEL_BAN_DEFAULT_TEMPORARY_HOURS = 24
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3600L

enum class ParcelBanDurationMode {
    ALWAYS,
    TEMPORARY,
}

data class PendingParcelBanTarget(
    val agentId: UUID,
    val displayName: String,
    val entryName: String = displayName,
    val clearManualInputs: Boolean = false,
)

private data class ParcelBanDurationPreset(
    val hours: Int,
    val labelResId: Int,
    val testTag: String,
)

private val PARCEL_BAN_DURATION_PRESETS = listOf(
    ParcelBanDurationPreset(
        hours = 1,
        labelResId = FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_preset_1h,
        testTag = "parcel_ban_duration_preset_1h",
    ),
    ParcelBanDurationPreset(
        hours = 24,
        labelResId = FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_preset_24h,
        testTag = "parcel_ban_duration_preset_24h",
    ),
    ParcelBanDurationPreset(
        hours = 168,
        labelResId = FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_preset_7d,
        testTag = "parcel_ban_duration_preset_7d",
    ),
)

/**
 * Parses temporary ban duration hours from user input, accepting whole numbers in
 * [PARCEL_BAN_MIN_HOURS]..[PARCEL_BAN_MAX_HOURS] and rejecting blank or out-of-range inputs.
 */
fun parseParcelBanHours(rawText: String): Int? {
    val parsed = rawText.trim().toIntOrNull() ?: return null
    return parsed.takeIf { it in PARCEL_BAN_MIN_HOURS..PARCEL_BAN_MAX_HOURS }
}

/**
 * Computes the `ParcelAccessEntry.time` Unix epoch seconds value matching Official Second Life
 * Viewer and Firestorm `LLFloaterBanDuration::onClickBan`: `0` for permanent bans, or
 * `(nowEpochSeconds + hours * 3600).toInt()` for temporary bans (1..8766 hours).
 */
fun computeParcelBanExpiryEpochSeconds(
    mode: ParcelBanDurationMode,
    hours: Int,
    nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
): Int {
    if (mode == ParcelBanDurationMode.ALWAYS) return 0
    val clampedHours = hours.coerceIn(PARCEL_BAN_MIN_HOURS, PARCEL_BAN_MAX_HOURS)
    return (nowEpochSeconds + clampedHours.toLong() * SECONDS_PER_HOUR)
        .coerceIn(1L, Int.MAX_VALUE.toLong())
        .toInt()
}

/**
 * Replaces any existing ban entry for [agentId] with a new [ParcelAccessEntry] carrying
 * [expiryEpochSeconds], ensuring re-banning updates the resident's expiry timestamp.
 */
fun upsertParcelBanEntry(
    existing: List<ParcelAccessEntry>,
    agentId: UUID,
    expiryEpochSeconds: Int,
    name: String,
): List<ParcelAccessEntry> = existing.filterNot { it.agentId == agentId } +
    ParcelAccessEntry(
        agentId = agentId,
        time = expiryEpochSeconds,
        name = name,
    )

/**
 * Formats a parcel ban entry's `time` field for display in the parcel banned list:
 * - `<= 0` -> "Always"
 * - positive `<= nowEpochSeconds` -> "Expired"
 * - positive future timestamp -> remaining hours/minutes/seconds (e.g. "23h 45m left", "45m left", "30s left")
 */
fun formatParcelBanRemainingDuration(
    context: Context,
    expiryEpochSeconds: Int,
    nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
): String {
    if (expiryEpochSeconds <= 0) {
        return context.getString(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_always)
    }
    val remainingSeconds = expiryEpochSeconds.toLong() - nowEpochSeconds
    if (remainingSeconds <= 0L) {
        return context.getString(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_expired)
    }
    return when {
        remainingSeconds >= SECONDS_PER_HOUR -> {
            val hours = remainingSeconds / SECONDS_PER_HOUR
            val minutes = (remainingSeconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
            if (minutes > 0L) {
                context.getString(
                    FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_remaining_hours_minutes,
                    hours,
                    minutes,
                )
            } else {
                context.getString(
                    FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_remaining_hours,
                    hours,
                )
            }
        }

        remainingSeconds >= SECONDS_PER_MINUTE -> {
            val minutes = remainingSeconds / SECONDS_PER_MINUTE
            context.getString(
                FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_remaining_minutes,
                minutes,
            )
        }

        else -> {
            context.getString(
                FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_remaining_seconds,
                remainingSeconds,
            )
        }
    }
}

@Composable
fun ParcelBanDurationDialog(
    residentName: String,
    onConfirm: (expiryEpochSeconds: Int) -> Unit,
    onDismiss: () -> Unit,
    initialMode: ParcelBanDurationMode = ParcelBanDurationMode.TEMPORARY,
    initialHours: Int = PARCEL_BAN_DEFAULT_TEMPORARY_HOURS,
    nowEpochSecondsProvider: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    val cs = MaterialTheme.colorScheme
    val destructiveContent = ColorContrast.bestOnColor(
        container = cs.error,
        preferred = cs.onError,
        alternate = cs.onSurface,
        minRatio = LocalLinkpointLook.current.textFloor,
    )
    var mode by remember(residentName, initialMode) { mutableStateOf(initialMode) }
    var hoursText by remember(residentName, initialHours) {
        mutableStateOf(initialHours.coerceIn(PARCEL_BAN_MIN_HOURS, PARCEL_BAN_MAX_HOURS).toString())
    }
    val parsedHours = parseParcelBanHours(hoursText)
    val isTemporary = mode == ParcelBanDurationMode.TEMPORARY
    val showHoursError = isTemporary && parsedHours == null
    val canConfirm = !isTemporary || parsedHours != null

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_title),
        subtitle = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_subtitle, residentName),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("parcel_ban_duration_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_ban_duration_cancel"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.settings_cache_settings_cancel))
            }
        },
        confirmButton = {
            val contentCs = MaterialTheme.colorScheme
            ThemedButton(
                onClick = {
                    val expiry = when (mode) {
                        ParcelBanDurationMode.ALWAYS -> 0

                        ParcelBanDurationMode.TEMPORARY -> {
                            val validHours = parsedHours ?: return@ThemedButton
                            computeParcelBanExpiryEpochSeconds(
                                mode = ParcelBanDurationMode.TEMPORARY,
                                hours = validHours,
                                nowEpochSeconds = nowEpochSecondsProvider(),
                            )
                        }
                    }
                    onConfirm(expiry)
                },
                enabled = canConfirm,
                variant = ThemedButtonVariant.PRIMARY,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.error,
                    contentColor = destructiveContent,
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_ban_duration_confirm"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.group_action_ban))
            }
        },
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
        ) {
            ThemedRadioRow(
                title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_always),
                summary = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_always_summary),
                selected = mode == ParcelBanDurationMode.ALWAYS,
                onClick = { mode = ParcelBanDurationMode.ALWAYS },
                modifier = Modifier.testTag("parcel_ban_duration_always"),
            )
            ThemedRadioRow(
                title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_temporary),
                selected = isTemporary,
                onClick = { mode = ParcelBanDurationMode.TEMPORARY },
                modifier = Modifier.testTag("parcel_ban_duration_temporary"),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = LocalLinkpointDensity.current.controlHorizontalPadding + LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            ThemedFlowActionRow(
                horizontalSpacing = density.listSpacing,
            ) {
                for (preset in PARCEL_BAN_DURATION_PRESETS) {
                    ThemedChip(
                        selected = isTemporary && parsedHours == preset.hours,
                        enabled = isTemporary,
                        onClick = {
                            mode = ParcelBanDurationMode.TEMPORARY
                            hoursText = preset.hours.toString()
                        },
                        label = { Text(stringResource(preset.labelResId)) },
                        modifier = Modifier.testTag(preset.testTag),
                    )
                }
            }
            ThemedTextField(
                value = hoursText,
                onValueChange = { input ->
                    hoursText = input.filter { it.isDigit() }.take(5)
                },
                enabled = isTemporary,
                label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_hours_label)) },
                isError = showHoursError,
                errorMessage = if (showHoursError) {
                    stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_hours_invalid)
                } else {
                    null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("parcel_ban_duration_hours_input"),
            )
        }
    }
}

@Composable
fun ParcelEditDetailsCard(
    host: ViewerHost,
    activeDraft: ParcelEditDraft,
    showEditDetails: Boolean,
    saving: Boolean,
    isSavingGeneral: Boolean,
    onToggleExpand: () -> Unit,
    onDraftChange: (ParcelEditDraft) -> Unit,
    onSaveGeneral: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedCard(
        containerColor = cs.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .testTag("parcel_edit_details_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = onToggleExpand,
                variant = ThemedButtonVariant.TEXT,
                stateDescription = stringResource(
                    if (showEditDetails) {
                        UiComponentsR.string.a11y_state_expanded
                    } else {
                        UiComponentsR.string.a11y_state_collapsed
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_edit_details_toggle"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.parcel_edit_details_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (showEditDetails) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                        contentDescription = null,
                    )
                }
            }
            if (showEditDetails) {
                ThemedTextField(
                    value = activeDraft.name,
                    onValueChange = { onDraftChange(activeDraft.withName(it)) },
                    label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_parcel_name)) },
                    singleLine = true,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("parcel_name_input"),
                )
                ThemedTextField(
                    value = activeDraft.description,
                    onValueChange = { onDraftChange(activeDraft.withDescription(it)) },
                    label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_description)) },
                    minLines = 2,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("parcel_description_input"),
                )
                ThemedButton(
                    onClick = onSaveGeneral,
                    enabled = !saving,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(
                            minHeight = 48.dp,
                        ).testTag("parcel_save_general"),
                ) {
                    if (isSavingGeneral) {
                        CrystalLoader(
                            modifier = Modifier.size(16.dp).testTag("parcel_save_general_progress"),
                            variant = CrystalLoaderVariant.Inline,
                            bounded = true,
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    }
                    Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_save_parcel_changes))
                }
            }
        }
    }
}

@Composable
fun ParcelSharedMediaCard(
    host: ViewerHost,
    parcel: ParcelInfo,
    activeDraft: ParcelEditDraft,
    canManage: Boolean,
    isMediaObscuredForVisitor: Boolean,
    canReloadMedia: Boolean,
    externalMediaUrl: String?,
    onMediaUrlChange: (String) -> Unit,
    onReloadMedia: () -> Unit,
    onOpenSharedMedia: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    ThemedAccordionBodyContainer(
        containerColor = look.cardSurface,
        shape = look.cardShape,
        modifier = modifier.fillMaxWidth(),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.parcel_shared_media_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                )
                val mediaType = parcel.media?.type?.takeIf { it.isNotBlank() && it != "none/none" }
                if (mediaType != null) {
                    Text(
                        text = mediaType,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedTextField(
                value = if (isMediaObscuredForVisitor) {
                    stringResource(FeatureWorldToolsR.string.parcel_media_url_hidden)
                } else {
                    activeDraft.mediaUrl
                },
                onValueChange = { if (canManage) onMediaUrlChange(it) },
                readOnly = !canManage,
                label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_parcel_media_url)) },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag("parcel_media_url_input"),
            )
            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 8.dp,
            ) {
                ThemedButton(
                    onClick = onReloadMedia,
                    enabled = canReloadMedia,
                    variant = ThemedButtonVariant.TONAL,
                    modifier =
                    Modifier
                        .defaultMinSize(
                            minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                            minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                        )
                        .testTag("parcel_reload_shared_media"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.parcel_action_reload_media))
                }
                ThemedButton(
                    onClick = onOpenSharedMedia,
                    enabled = externalMediaUrl != null,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier =
                    Modifier
                        .defaultMinSize(
                            minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                            minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                        )
                        .testTag("parcel_open_shared_media"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.OpenExternal,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_open_shared_media))
                }
            }
        }
    }
}

@Composable
fun ParcelAudioPrivacyCard(
    draft: ParcelEditDraft,
    canManage: Boolean,
    hasParcelPropertiesUpdateCap: Boolean,
    haveNewParcelLimitData: Boolean = draft.baseline.haveNewParcelLimitData,
    onDraftChange: (ParcelEditDraft) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val soundLocalEnabled = (draft.flags and ParcelFlags.SOUND_LOCAL) != 0L
    val parcelVoiceEnabled = (draft.flags and ParcelFlags.ALLOW_VOICE_CHAT) != 0L
    val voiceRestrictedToParcel =
        parcelVoiceEnabled && (draft.flags and ParcelFlags.USE_ESTATE_VOICE_CHAN) == 0L
    val avatarSoundsSupported = hasParcelPropertiesUpdateCap && haveNewParcelLimitData
    val avatarSoundsEnabled = canManage && avatarSoundsSupported
    val selectedAvatarSoundMode = if (avatarSoundsSupported) {
        ParcelAvatarSoundMode.fromBooleans(
            anyAvSounds = draft.anyAvSounds,
            groupAvSounds = draft.groupAvSounds,
        )
    } else {
        ParcelAvatarSoundMode.EVERYONE
    }
    val avatarSoundOptions = listOf(
        ThemedSegmentedOption(
            value = ParcelAvatarSoundMode.EVERYONE,
            label = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_avatar_sounds_everyone),
            enabled = avatarSoundsEnabled,
            testTag = "parcel_avatar_sounds_everyone",
        ),
        ThemedSegmentedOption(
            value = ParcelAvatarSoundMode.GROUP,
            label = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_avatar_sounds_group),
            enabled = avatarSoundsEnabled,
            testTag = "parcel_avatar_sounds_group",
        ),
        ThemedSegmentedOption(
            value = ParcelAvatarSoundMode.OFF,
            label = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_avatar_sounds_off),
            enabled = avatarSoundsEnabled,
            testTag = "parcel_avatar_sounds_off",
        ),
    )
    ThemedAccordionBodyContainer(
        containerColor = cs.surfaceContainerLow,
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag("parcel_audio_privacy_card"),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_audio_privacy_title))
            Text(
                text = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_avatar_sounds_title),
                style = MaterialTheme.typography.titleSmall,
                color = contentCs.onSurface,
            )
            ThemedSegmentedSelector(
                options = avatarSoundOptions,
                selectedValue = selectedAvatarSoundMode,
                onSelect = { mode ->
                    if (avatarSoundsEnabled && mode != selectedAvatarSoundMode) {
                        onDraftChange(draft.withAvatarSoundMode(mode))
                    }
                },
                role = Role.RadioButton,
                fillMaxWidth = true,
                scrollable = false,
                compact = true,
                minTouchTargetHeight = 48.dp,
                containerTestTag = "parcel_avatar_sounds_selector",
                modifier = Modifier.fillMaxWidth(),
            )
            if (avatarSoundsSupported) {
                val avatarSoundsCaptionRes = when (selectedAvatarSoundMode) {
                    ParcelAvatarSoundMode.EVERYONE -> FeatureWorldToolsR.string.settings_parcel_admin_avatar_sounds_caption_everyone
                    ParcelAvatarSoundMode.GROUP -> FeatureWorldToolsR.string.settings_parcel_admin_avatar_sounds_caption_group
                    ParcelAvatarSoundMode.OFF -> FeatureWorldToolsR.string.settings_parcel_admin_avatar_sounds_caption_off
                }
                Text(
                    text = stringResource(avatarSoundsCaptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("parcel_avatar_sounds_caption"),
                )
            } else {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_avatar_sounds_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("parcel_avatar_sounds_unsupported_note"),
                )
            }
            ThemedHorizontalDivider()
            if (!hasParcelPropertiesUpdateCap) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_obscure_cap_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("parcel_obscure_cap_unsupported_note"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_obscure_music_title),
                summary = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_obscure_music_summary),
                checked = draft.obscureMusic,
                onCheckedChange = { on ->
                    if (canManage && hasParcelPropertiesUpdateCap) {
                        onDraftChange(draft.withObscureMusic(on))
                    }
                },
                enabled = canManage && hasParcelPropertiesUpdateCap,
                modifier = Modifier.testTag("parcel_obscure_music_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_obscure_media_title),
                summary = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_obscure_media_summary),
                checked = draft.obscureMedia,
                onCheckedChange = { on ->
                    if (canManage && hasParcelPropertiesUpdateCap) {
                        onDraftChange(draft.withObscureMedia(on))
                    }
                },
                enabled = canManage && hasParcelPropertiesUpdateCap,
                modifier = Modifier.testTag("parcel_obscure_media_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_sound_local_title),
                summary = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_sound_local_summary),
                checked = soundLocalEnabled,
                onCheckedChange = { on ->
                    if (canManage) {
                        val nextFlags =
                            if (on) {
                                draft.flags or ParcelFlags.SOUND_LOCAL
                            } else {
                                draft.flags and ParcelFlags.SOUND_LOCAL.inv()
                            }
                        onDraftChange(draft.withFlags(nextFlags))
                    }
                },
                enabled = canManage,
                modifier = Modifier.testTag("parcel_sound_local_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_voice_restrict_title),
                summary = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_voice_restrict_summary),
                checked = voiceRestrictedToParcel,
                onCheckedChange = { on ->
                    if (canManage && parcelVoiceEnabled) {
                        val nextFlags =
                            if (on) {
                                draft.flags and ParcelFlags.USE_ESTATE_VOICE_CHAN.inv()
                            } else {
                                draft.flags or ParcelFlags.USE_ESTATE_VOICE_CHAN
                            }
                        onDraftChange(draft.withFlags(nextFlags))
                    }
                },
                enabled = canManage && parcelVoiceEnabled,
                modifier = Modifier.testTag("parcel_voice_restrict_switch"),
            )
        }
    }
}

@Composable
fun ParcelOwnershipAccessCard(
    parcel: ParcelInfo,
    knownNames: Map<UUID, String>,
    groups: List<GroupInfo>,
    modifier: Modifier = Modifier,
    selfId: UUID? = null,
) {
    val cs = MaterialTheme.colorScheme
    val privacyPolicy = LocalDisplayPrivacyPolicy.current
    val anonymousResidentLabel = stringResource(UiComponentsR.string.system_dialog_anonymous_resident)
    val validGroupId = parcel.groupId?.takeIf { it != Messages.NULL_UUID }
    val groupName = validGroupId?.let { gid ->
        groups.firstOrNull { it.id == gid }?.name?.takeIf { it.isNotBlank() }
    }
    val ownerValue =
        if (parcel.isGroupOwned) {
            groupName
                ?: parcel.ownerId?.takeIf { it != Messages.NULL_UUID }?.let { oid ->
                    groups.firstOrNull { it.id == oid }?.name?.takeIf { it.isNotBlank() }
                }
                ?: stringResource(FeatureWorldToolsR.string.parcel_ownership_group_owned)
        } else {
            parcel.ownerId?.takeIf { it != Messages.NULL_UUID }?.let { oid ->
                val rawOwner = resolveResidentDisplayName(knownNames[oid], "Loading resident...")
                resolveParcelAccessResidentLabel(
                    rawLabel = rawOwner,
                    agentId = oid,
                    selfId = selfId,
                    hideNames = privacyPolicy.hideNames,
                    anonymousLabel = anonymousResidentLabel,
                )
            } ?: "—"
        }
    val groupDeedValue =
        when {
            parcel.isGroupOwned && groupName != null ->
                stringResource(FeatureWorldToolsR.string.parcel_ownership_group_deeded_named, groupName)

            parcel.isGroupOwned ->
                stringResource(FeatureWorldToolsR.string.parcel_ownership_group_deeded)

            groupName != null -> groupName

            validGroupId != null -> stringResource(FeatureWorldToolsR.string.parcel_ownership_group_set)

            else -> stringResource(FeatureWorldToolsR.string.parcel_ownership_group_none)
        }
    val isForSale = (parcel.parcelFlags and ParcelFlags.FOR_SALE) != 0L
    val saleValue =
        if (isForSale) {
            stringResource(FeatureWorldToolsR.string.parcel_ownership_sale_for_sale_price, parcel.salePrice)
        } else {
            stringResource(FeatureWorldToolsR.string.parcel_ownership_sale_not_for_sale)
        }
    val hasSnapshot = parcel.snapshotId != null && parcel.snapshotId != Messages.NULL_UUID
    val isPublicDirectory = (parcel.parcelFlags and ParcelFlags.SHOW_DIRECTORY) != 0L
    val snapshotValue =
        when {
            isPublicDirectory && hasSnapshot -> stringResource(FeatureWorldToolsR.string.parcel_ownership_snapshot_public_set)
            isPublicDirectory -> stringResource(FeatureWorldToolsR.string.parcel_ownership_snapshot_public_none)
            hasSnapshot -> stringResource(FeatureWorldToolsR.string.parcel_ownership_snapshot_private_set)
            else -> stringResource(FeatureWorldToolsR.string.parcel_ownership_snapshot_private_none)
        }

    var expanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.PARCEL_OWNERSHIP_ACCESS))
    }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.parcel_ownership_access_title),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        count = 4,
        hasActiveOverride = isForSale || parcel.isGroupOwned,
        modifier = Modifier.testTag("parcel_ownership_access_accordion"),
        containerModifier = modifier
            .fillMaxWidth()
            .testTag("parcel_ownership_access_card"),
    ) {
        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainerLow,
            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.cardPadding),
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ParcelSummaryFieldTile(
                        label = stringResource(FeatureWorldToolsR.string.parcel_ownership_owner_label),
                        value = ownerValue,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("parcel_ownership_owner"),
                    )
                    ParcelSummaryFieldTile(
                        label = stringResource(FeatureWorldToolsR.string.parcel_ownership_group_label),
                        value = groupDeedValue,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("parcel_ownership_group"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ParcelSummaryFieldTile(
                        label = stringResource(FeatureWorldToolsR.string.parcel_ownership_sale_label),
                        value = saleValue,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("parcel_ownership_sale"),
                    )
                    ParcelSummaryFieldTile(
                        label = stringResource(FeatureWorldToolsR.string.parcel_ownership_snapshot_label),
                        value = snapshotValue,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("parcel_ownership_snapshot"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ParcelSummaryFieldTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainer,
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = contentCs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private data class ParcelFlagSummaryItem(
    val tag: String,
    @param:StringRes val labelRes: Int,
    val enabled: Boolean,
)

@Composable
fun ParcelFlagsSummaryCard(
    parcelFlags: Long,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val items = listOf(
        ParcelFlagSummaryItem(
            tag = "parcel_flag_voice_chat",
            labelRes = FeatureWorldToolsR.string.parcel_flag_voice_chat,
            enabled = (parcelFlags and ParcelFlags.ALLOW_VOICE_CHAT) != 0L,
        ),
        ParcelFlagSummaryItem(
            tag = "parcel_flag_run_scripts",
            labelRes = FeatureWorldToolsR.string.parcel_flag_run_scripts,
            enabled = (parcelFlags and (ParcelFlags.ALLOW_OTHER_SCRIPTS or ParcelFlags.ALLOW_GROUP_SCRIPTS)) != 0L,
        ),
        ParcelFlagSummaryItem(
            tag = "parcel_flag_fly_enabled",
            labelRes = FeatureWorldToolsR.string.parcel_flag_fly_enabled,
            enabled = (parcelFlags and ParcelFlags.ALLOW_FLY) != 0L,
        ),
        ParcelFlagSummaryItem(
            tag = "parcel_flag_push_restricted",
            labelRes = FeatureWorldToolsR.string.parcel_flag_push_restricted,
            enabled = (parcelFlags and ParcelFlags.RESTRICT_PUSHOBJECT) != 0L,
        ),
        ParcelFlagSummaryItem(
            tag = "parcel_flag_safe_area",
            labelRes = FeatureWorldToolsR.string.parcel_flag_safe_area,
            enabled = (parcelFlags and ParcelFlags.ALLOW_DAMAGE) == 0L,
        ),
        ParcelFlagSummaryItem(
            tag = "parcel_flag_create_objects",
            labelRes = FeatureWorldToolsR.string.parcel_flag_create_objects,
            enabled = (parcelFlags and ParcelFlags.CREATE_OBJECTS) != 0L,
        ),
        ParcelFlagSummaryItem(
            tag = "parcel_flag_edit_terrain",
            labelRes = FeatureWorldToolsR.string.parcel_flag_edit_terrain,
            enabled = (parcelFlags and ParcelFlags.ALLOW_TERRAFORM) != 0L,
        ),
    )

    ThemedCard(
        containerColor = cs.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .testTag("parcel_flags_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.parcel_flags_card_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.onSurface,
            )
            AdaptiveTileGrid(
                items = items,
                minColumnWidth = 160.dp,
                maxColumns = 4,
            ) { flag, itemModifier ->
                ParcelFlagStatusTile(
                    label = stringResource(flag.labelRes),
                    enabled = flag.enabled,
                    modifier = itemModifier.testTag(flag.tag),
                )
            }
        }
    }
}

@Composable
private fun ParcelFlagStatusTile(
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val stateLabel = stringResource(
        if (enabled) FeatureWorldToolsR.string.parcel_flag_state_enabled else FeatureWorldToolsR.string.parcel_flag_state_disabled,
    )
    // guardrail-allow-unforwarded-enabled: enabled reflects read-only parcel flag state, not interactive enablement
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainer,
        modifier = modifier.semantics(mergeDescendants = true) {
            stateDescription = stateLabel
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (enabled) LinkpointIcons.Status.Confirm else LinkpointIcons.Action.Close,
                contentDescription = null,
                tint = if (enabled) contentCs.primary else contentCs.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) contentCs.onSurface else contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
