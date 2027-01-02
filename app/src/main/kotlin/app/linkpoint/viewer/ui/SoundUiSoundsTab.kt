package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.UiSoundCategory
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.audio.UiSoundEffectiveSource
import app.linkpoint.viewer.audio.UiSoundRowEffectiveState
import app.linkpoint.viewer.audio.UiSoundUuidValidationResult
import app.linkpoint.viewer.audio.UiSoundUuidValidator
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ManualUuidDisclosure
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointExpandableSemantics
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveUiAudioProfile
import app.linkpoint.viewer.ui.components.themedAudioClickable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@StringRes
internal fun UiSoundEffect.labelRes(): Int = when (this) {
    UiSoundEffect.CHAT_MESSAGE -> R.string.sound_ui_event_chat_message
    UiSoundEffect.CHAT_TYPING -> R.string.sound_ui_event_chat_typing
    UiSoundEffect.IM_RECEIVED -> R.string.sound_ui_event_im_received
    UiSoundEffect.VIP_FRIEND_IM -> R.string.sound_ui_event_vip_friend_im
    UiSoundEffect.GROUP_CHAT_MESSAGE -> R.string.sound_ui_event_group_chat_message
    UiSoundEffect.CONFERENCE_CHAT_MESSAGE -> R.string.sound_ui_event_conference_chat_message
    UiSoundEffect.GROUP_NOTICE -> R.string.sound_ui_event_group_notice
    UiSoundEffect.OFFER_RECEIVED -> R.string.sound_ui_event_offer_received
    UiSoundEffect.FRIEND_ONLINE -> R.string.sound_ui_event_friend_online
    UiSoundEffect.FRIEND_OFFLINE -> R.string.sound_ui_event_friend_offline
    UiSoundEffect.MONEY_INCREASE -> R.string.sound_ui_event_money_increase
    UiSoundEffect.MONEY_DECREASE -> R.string.sound_ui_event_money_decrease
    UiSoundEffect.INVENTORY_UNPACKED -> R.string.sound_ui_event_inventory_unpacked
    UiSoundEffect.TELEPORT -> R.string.sound_ui_event_teleport
    UiSoundEffect.SNAPSHOT_SHUTTER -> R.string.sound_ui_event_snapshot_shutter
    UiSoundEffect.RADAR_ALERT -> R.string.sound_ui_event_radar_alert
    UiSoundEffect.RADAR_WATCHLIST_ALERT -> R.string.sound_ui_event_radar_watchlist_alert
    UiSoundEffect.ALERT -> R.string.sound_ui_event_alert
    UiSoundEffect.KEYWORD_ALERT -> R.string.sound_ui_event_keyword_alert
    UiSoundEffect.HEALTH_REDUCTION -> R.string.world_combat_damage_alert_sound_label
}

@StringRes
private fun UiSoundCategory.labelRes(): Int = when (this) {
    UiSoundCategory.CHAT -> R.string.sound_ui_category_chat_title
    UiSoundCategory.IM_AND_GROUPS -> R.string.sound_ui_category_im_groups_title
    UiSoundCategory.INVENTORY_AND_COMMERCE -> R.string.sound_ui_category_inventory_title
    UiSoundCategory.WORLD_EVENTS -> R.string.sound_ui_category_world_title
    UiSoundCategory.CAMERA_AND_UI -> R.string.sound_ui_category_camera_title
}

@Composable
internal fun SoundUiSoundsTabContent(
    host: ViewerHost,
    cfg: AudioSettings,
    notificationToneUris: Map<BackgroundNotificationChannel, String?>,
) {
    val density = LocalLinkpointDensity.current
    val ctx = LocalContext.current
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var expandedEffectName by rememberSaveable { mutableStateOf<String?>(UiSoundEffect.MONEY_INCREASE.name) }
    var categoriesExpanded by rememberSaveable {
        mutableStateOf(isSoundControlsSectionDefaultExpanded(SoundControlsSectionIds.UI_SOUNDS_CATEGORIES))
    }
    var previewsExpanded by rememberSaveable {
        mutableStateOf(isSoundControlsSectionDefaultExpanded(SoundControlsSectionIds.UI_SOUNDS_PREVIEWS))
    }
    var pickerTargetEffect by remember { mutableStateOf<UiSoundEffect?>(null) }

    val soundNameByAssetId = remember(inventory.items, cfg.customUiSoundUuids) {
        buildMap<UUID, String> {
            for (effect in UiSoundEffect.entries) {
                val customUuid = cfg.customSoundUuidFor(effect) ?: continue
                if (customUuid in this) continue
                val name = inventory.findItemNameByAssetId(
                    assetId = customUuid,
                    assetType = InventoryActionLogic.ASSET_SOUND,
                    requireNonBlankName = true,
                )
                if (name != null) {
                    this[customUuid] = name
                }
            }
        }
    }

    val normalizedQuery = searchQuery.trim()
    val effectsToShow = UiSoundEffect.entries.filter { effect ->
        if (normalizedQuery.isEmpty()) {
            true
        } else {
            val title = ctx.getString(effect.labelRes())
            val category = ctx.getString(effect.category.labelRes())
            val customUuid = cfg.customSoundUuidFor(effect)
            val customName = customUuid?.let { soundNameByAssetId[it] }.orEmpty()
            title.contains(normalizedQuery, ignoreCase = true) ||
                category.contains(normalizedQuery, ignoreCase = true) ||
                (customUuid?.toString()?.contains(normalizedQuery, ignoreCase = true) == true) ||
                customName.contains(normalizedQuery, ignoreCase = true)
        }
    }

    ResponsiveLazyColumn(
        modifier = Modifier.fillMaxSize(),
        listModifier = Modifier.testTag("sound_ui_sounds_list"),
        maxWidth = 760.dp,
        applyShellOverlayBottomPadding = true,
    ) {
        item(key = "local_ui_sounds") {
            val activePack = LocalLinkpointLayout.current
            val activeProfile = resolveUiAudioProfile(
                navChrome = activePack.navChrome,
                packThemeEnabled = cfg.uiPackAudioThemeEnabled,
            )
            val packThemeSummary = if (cfg.uiPackAudioThemeEnabled) {
                stringResource(
                    R.string.sound_ui_pack_theme_summary,
                    stringResource(activeProfile.labelRes),
                    activePack.name,
                )
            } else {
                stringResource(R.string.sound_ui_pack_theme_summary_neutral)
            }
            ThemedToolPanel(
                title = stringResource(R.string.sound_ui_panel_title),
                subtitle = if (cfg.uiSoundsOn) {
                    stringResource(R.string.sound_ui_panel_subtitle_on, (cfg.uiSoundsVolume * 100).roundToInt())
                } else {
                    stringResource(R.string.sound_ui_panel_subtitle_off)
                },
            ) {
                ThemedSwitchRow(
                    title = stringResource(R.string.sound_ui_chimes_title),
                    summary = stringResource(R.string.sound_ui_chimes_summary),
                    checked = cfg.uiSoundsOn,
                    onCheckedChange = { on -> host.setAudio { it.copy(uiSoundsOn = on) } },
                    modifier = Modifier.testTag("sound_ui_switch"),
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.sound_ui_chimes_volume_label),
                    value = cfg.uiSoundsVolume,
                    onValueChange = { v -> host.setAudio { it.copy(uiSoundsVolume = v) } },
                    enabled = cfg.uiSoundsOn,
                    unit = SliderValueUnit.PERCENT,
                    sliderModifier = Modifier.testTag("sound_ui_slider"),
                )
                ThemedHorizontalDivider()
                val defaults = remember { AudioSettings() }
                val hasCategoryOverrides = cfg.chatSoundsOn != defaults.chatSoundsOn ||
                    cfg.imAndGroupSoundsOn != defaults.imAndGroupSoundsOn ||
                    cfg.inventoryAndCommerceSoundsOn != defaults.inventoryAndCommerceSoundsOn ||
                    cfg.worldEventSoundsOn != defaults.worldEventSoundsOn ||
                    cfg.cameraAndUiSoundsOn != defaults.cameraAndUiSoundsOn ||
                    cfg.uiInteractionSoundsOn != defaults.uiInteractionSoundsOn ||
                    cfg.uiPackAudioThemeEnabled != defaults.uiPackAudioThemeEnabled
                ThemedAccordionSection(
                    title = stringResource(R.string.sound_ui_categories_section),
                    expanded = categoriesExpanded,
                    onToggle = { categoriesExpanded = !categoriesExpanded },
                    hasActiveOverride = hasCategoryOverrides,
                    activeBadgeTestTag = "sound_ui_categories_accordion_override_badge",
                    modifier = Modifier.testTag("sound_ui_categories_accordion"),
                ) {
                    ThemedSwitchRow(
                        title = stringResource(R.string.sound_ui_category_chat_title),
                        summary = stringResource(R.string.sound_ui_category_chat_summary),
                        checked = cfg.chatSoundsOn,
                        enabled = cfg.effectiveUiOn,
                        onCheckedChange = { on -> host.setAudio { it.withCategoryEnabled(UiSoundCategory.CHAT, on) } },
                        modifier = Modifier.testTag("sound_category_chat"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.sound_ui_category_im_groups_title),
                        summary = stringResource(R.string.sound_ui_category_im_groups_summary),
                        checked = cfg.imAndGroupSoundsOn,
                        enabled = cfg.effectiveUiOn,
                        onCheckedChange = { on -> host.setAudio { it.withCategoryEnabled(UiSoundCategory.IM_AND_GROUPS, on) } },
                        modifier = Modifier.testTag("sound_category_im_groups"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.sound_ui_category_inventory_title),
                        summary = stringResource(R.string.sound_ui_category_inventory_summary),
                        checked = cfg.inventoryAndCommerceSoundsOn,
                        enabled = cfg.effectiveUiOn,
                        onCheckedChange = { on ->
                            host.setAudio { it.withCategoryEnabled(UiSoundCategory.INVENTORY_AND_COMMERCE, on) }
                        },
                        modifier = Modifier.testTag("sound_category_inventory_commerce"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.sound_ui_category_world_title),
                        summary = stringResource(R.string.sound_ui_category_world_summary),
                        checked = cfg.worldEventSoundsOn,
                        enabled = cfg.effectiveUiOn,
                        onCheckedChange = { on -> host.setAudio { it.withCategoryEnabled(UiSoundCategory.WORLD_EVENTS, on) } },
                        modifier = Modifier.testTag("sound_category_world_events"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.sound_ui_category_camera_title),
                        summary = stringResource(R.string.sound_ui_category_camera_summary),
                        checked = cfg.cameraAndUiSoundsOn,
                        enabled = cfg.effectiveUiOn,
                        onCheckedChange = { on -> host.setAudio { it.withCategoryEnabled(UiSoundCategory.CAMERA_AND_UI, on) } },
                        modifier = Modifier.testTag("sound_category_camera_ui"),
                    )
                    ThemedHorizontalDivider()
                    ThemedSwitchRow(
                        title = stringResource(R.string.sound_ui_interaction_cues_title),
                        summary = stringResource(R.string.sound_ui_interaction_cues_summary),
                        checked = cfg.uiInteractionSoundsOn,
                        enabled = cfg.effectiveUiOn,
                        onCheckedChange = { on -> host.setAudio { it.copy(uiInteractionSoundsOn = on) } },
                        modifier = Modifier.testTag("sound_ui_interaction_switch"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.sound_ui_pack_theme_title),
                        summary = packThemeSummary,
                        checked = cfg.uiPackAudioThemeEnabled,
                        enabled = cfg.effectiveUiInteractionOn,
                        onCheckedChange = { on -> host.setAudio { it.copy(uiPackAudioThemeEnabled = on) } },
                        modifier = Modifier.testTag("sound_ui_pack_theme_switch"),
                    )
                }
                ThemedAccordionSection(
                    title = stringResource(R.string.sound_ui_preview_section),
                    expanded = previewsExpanded,
                    onToggle = { previewsExpanded = !previewsExpanded },
                    modifier = Modifier.testTag("sound_ui_preview_accordion"),
                ) {
                    val silentToneLabel = stringResource(R.string.sound_notif_tone_silent)
                    val parentMutedLabel = stringResource(R.string.sound_ui_source_parent_muted)
                    val eventMutedLabel = stringResource(R.string.sound_ui_source_muted)
                    val chatPreviewState = UiSoundRowEffectiveState.resolve(
                        effect = UiSoundEffect.CHAT_MESSAGE,
                        settings = cfg,
                        notificationToneUris = notificationToneUris,
                    )
                    val imPreviewState = UiSoundRowEffectiveState.resolve(
                        effect = UiSoundEffect.IM_RECEIVED,
                        settings = cfg,
                        notificationToneUris = notificationToneUris,
                    )
                    val offerPreviewState = UiSoundRowEffectiveState.resolve(
                        effect = UiSoundEffect.OFFER_RECEIVED,
                        settings = cfg,
                        notificationToneUris = notificationToneUris,
                    )
                    val paymentPreviewState = UiSoundRowEffectiveState.resolve(
                        effect = UiSoundEffect.MONEY_INCREASE,
                        settings = cfg,
                        notificationToneUris = notificationToneUris,
                    )
                    val teleportPreviewState = UiSoundRowEffectiveState.resolve(
                        effect = UiSoundEffect.TELEPORT,
                        settings = cfg,
                        notificationToneUris = notificationToneUris,
                    )
                    val shutterPreviewState = UiSoundRowEffectiveState.resolve(
                        effect = UiSoundEffect.SNAPSHOT_SHUTTER,
                        settings = cfg,
                        notificationToneUris = notificationToneUris,
                    )
                    fun previewChipStateDescription(state: UiSoundRowEffectiveState): String? = when (state.source) {
                        UiSoundEffectiveSource.SILENT_NOTIFICATION_TONE -> silentToneLabel
                        UiSoundEffectiveSource.PARENT_MUTED -> parentMutedLabel
                        UiSoundEffectiveSource.EVENT_MUTED -> eventMutedLabel
                        else -> null
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        ThemedChip(
                            label = stringResource(R.string.sound_ui_preview_chat),
                            icon = if (chatPreviewState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                            onClick = {
                                host.stopNotificationTonePreview()
                                host.uiSounds.playPreview(UiSoundEffect.CHAT_MESSAGE)
                            },
                            enabled = chatPreviewState.canPreview,
                            stateDescription = previewChipStateDescription(chatPreviewState),
                            // ui-audio-quiet: sound preview chip avoids masking the previewed UI sound
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sound_test_chat"),
                        )
                        ThemedChip(
                            label = stringResource(R.string.sound_ui_preview_im),
                            icon = if (imPreviewState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                            onClick = {
                                host.stopNotificationTonePreview()
                                host.uiSounds.playPreview(UiSoundEffect.IM_RECEIVED)
                            },
                            enabled = imPreviewState.canPreview,
                            stateDescription = previewChipStateDescription(imPreviewState),
                            // ui-audio-quiet: sound preview chip avoids masking the previewed UI sound
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sound_test_im"),
                        )
                        ThemedChip(
                            label = stringResource(R.string.sound_ui_preview_offer),
                            icon = if (offerPreviewState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                            onClick = {
                                host.stopNotificationTonePreview()
                                host.uiSounds.playPreview(UiSoundEffect.OFFER_RECEIVED)
                            },
                            enabled = offerPreviewState.canPreview,
                            stateDescription = previewChipStateDescription(offerPreviewState),
                            // ui-audio-quiet: sound preview chip avoids masking the previewed UI sound
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sound_test_offer"),
                        )
                        ThemedChip(
                            label = stringResource(R.string.sound_ui_preview_payment),
                            icon = if (paymentPreviewState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                            onClick = {
                                host.stopNotificationTonePreview()
                                host.uiSounds.playPreview(UiSoundEffect.MONEY_INCREASE)
                            },
                            enabled = paymentPreviewState.canPreview,
                            stateDescription = previewChipStateDescription(paymentPreviewState),
                            // ui-audio-quiet: sound preview chip avoids masking the previewed UI sound
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sound_test_payment"),
                        )
                        ThemedChip(
                            label = stringResource(R.string.sound_ui_preview_teleport),
                            icon = if (teleportPreviewState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                            onClick = {
                                host.stopNotificationTonePreview()
                                host.uiSounds.playPreview(UiSoundEffect.TELEPORT)
                            },
                            enabled = teleportPreviewState.canPreview,
                            stateDescription = previewChipStateDescription(teleportPreviewState),
                            // ui-audio-quiet: sound preview chip avoids masking the previewed UI sound
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sound_test_tp"),
                        )
                        ThemedChip(
                            label = stringResource(R.string.sound_ui_preview_shutter),
                            icon = if (shutterPreviewState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                            onClick = {
                                host.stopNotificationTonePreview()
                                host.uiSounds.playPreview(UiSoundEffect.SNAPSHOT_SHUTTER)
                            },
                            enabled = shutterPreviewState.canPreview,
                            stateDescription = previewChipStateDescription(shutterPreviewState),
                            // ui-audio-quiet: sound preview chip avoids masking the previewed UI sound
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sound_test_shutter"),
                        )
                        ThemedChip(
                            label = stringResource(R.string.sound_preview_tab_drawer_cue),
                            onClick = {
                                host.stopNotificationTonePreview()
                                host.uiSounds.playInteraction(
                                    sound = UiInteractionSound.DRAWER_OPEN,
                                    navChrome = activePack.navChrome,
                                    userInitiated = true,
                                )
                            },
                            enabled = cfg.effectiveUiInteractionOn,
                            // ui-audio-quiet: sound preview chip avoids masking the previewed transition cue
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sound_test_tab_drawer"),
                        )
                        ThemedChip(
                            label = stringResource(R.string.sound_preview_pack_switch_cue),
                            onClick = {
                                host.stopNotificationTonePreview()
                                host.uiSounds.playInteraction(
                                    sound = UiInteractionSound.LAYOUT_SWITCH,
                                    navChrome = activePack.navChrome,
                                    userInitiated = true,
                                )
                            },
                            enabled = cfg.effectiveUiInteractionOn,
                            // ui-audio-quiet: sound preview chip avoids masking the previewed pack-switch cue
                            playInteractionSound = false,
                            modifier = Modifier.testTag("sound_test_pack_switch"),
                        )
                    }
                }
            }
        }

        item(key = "money_threshold_card") {
            MoneyThresholdCard(
                threshold = cfg.moneyChangeSoundThreshold,
                onChangeThreshold = { next ->
                    host.setAudio { it.withMoneyChangeSoundThreshold(next) }
                },
            )
        }

        item(key = "ui_sounds_search") {
            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sound_ui_sounds_search"),
                accessibilityLabel = stringResource(R.string.sound_ui_filter_placeholder),
                placeholder = { Text(stringResource(R.string.sound_ui_filter_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Search,
                        contentDescription = null,
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.testTag("sound_ui_sounds_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(R.string.sound_ui_filter_clear),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
            )
        }

        if (effectsToShow.isEmpty()) {
            item(key = "ui_sounds_empty") {
                ThemedCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.sound_ui_filter_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("sound_ui_sounds_empty"),
                    )
                }
            }
        } else {
            items(
                items = effectsToShow,
                key = { effect -> "ui_sound_event_${effect.name}" },
            ) { effect ->
                val effectiveState = UiSoundRowEffectiveState.resolve(
                    effect = effect,
                    settings = cfg,
                    notificationToneUris = notificationToneUris,
                )
                val customSoundName = effectiveState.customSoundUuid?.let { soundNameByAssetId[it] }
                val isExpanded = expandedEffectName == effect.name

                UiSoundEventCard(
                    effectiveState = effectiveState,
                    customSoundName = customSoundName,
                    expanded = isExpanded,
                    onToggleExpand = {
                        expandedEffectName = if (isExpanded) null else effect.name
                    },
                    onToggleEnabled = { enabled ->
                        host.setAudio { it.withEffectMuted(effect, !enabled) }
                    },
                    onCommitUuid = { uuid ->
                        host.setAudio { it.withCustomSoundUuid(effect, uuid) }
                    },
                    onPreview = {
                        host.stopNotificationTonePreview()
                        host.inventorySoundPreview.stop()
                        host.uiSounds.playPreview(effect)
                    },
                    onPickFromInventory = { pickerTargetEffect = effect },
                    onReset = {
                        host.setAudio {
                            it.withCustomSoundUuid(effect, null)
                                .withEffectMuted(effect, false)
                        }
                    },
                    onCopyUuid = { uuidText ->
                        val clipboard = ctx.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText(ctx.getString(effect.labelRes()), uuidText))
                    },
                )
            }
        }
    }

    val targetEffect = pickerTargetEffect
    if (targetEffect != null) {
        UiSoundInventoryPickerDialog(
            host = host,
            effect = targetEffect,
            onSelectSound = { assetId ->
                host.setAudio { it.withCustomSoundUuid(targetEffect, assetId) }
                pickerTargetEffect = null
            },
            onDismiss = { pickerTargetEffect = null },
        )
    }
}

@Composable
internal fun MoneyThresholdCard(
    threshold: Int,
    onChangeThreshold: (Int) -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val formattedValue = stringResource(R.string.sound_ui_money_threshold_value, threshold)
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sound_ui_money_threshold_card"),
    ) {
        AdaptiveContentActionRow(
            horizontalSpacing = density.listSpacing,
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.sound_ui_money_threshold_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.sound_ui_money_threshold_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            actions = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    ThemedIconButton(
                        onClick = { onChangeThreshold((threshold - 1).coerceAtLeast(0)) },
                        enabled = threshold > 0,
                        modifier = Modifier
                            .defaultMinSize(48.dp, 48.dp)
                            .testTag("sound_ui_money_threshold_decrease"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Decrease,
                            contentDescription = stringResource(R.string.sound_ui_money_threshold_decrease),
                        )
                    }
                    Text(
                        text = formattedValue,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("sound_ui_money_threshold_value"),
                    )
                    ThemedIconButton(
                        onClick = { onChangeThreshold(threshold + 1) },
                        modifier = Modifier
                            .defaultMinSize(48.dp, 48.dp)
                            .testTag("sound_ui_money_threshold_increase"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Add,
                            contentDescription = stringResource(R.string.sound_ui_money_threshold_increase),
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun UiSoundEventCard(
    effectiveState: UiSoundRowEffectiveState,
    customSoundName: String?,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onCommitUuid: (UUID?) -> Unit,
    onPreview: () -> Unit,
    onPickFromInventory: () -> Unit,
    onReset: () -> Unit,
    onCopyUuid: (String) -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val effect = effectiveState.effect
    val customUuid = effectiveState.customSoundUuid
    val tagSuffix = effect.name.lowercase()

    var uuidDraft by remember(effect, customUuid) {
        mutableStateOf(customUuid?.toString().orEmpty())
    }
    var showManualUuid by remember(effect) { mutableStateOf(false) }
    val validation = remember(uuidDraft) { UiSoundUuidValidator.validateInput(uuidDraft) }
    val errorText = when (validation) {
        is UiSoundUuidValidationResult.InvalidFormat -> stringResource(R.string.sound_ui_uuid_error_malformed)

        is UiSoundUuidValidationResult.SentinelUuid -> stringResource(R.string.sound_ui_uuid_error_sentinel)

        is UiSoundUuidValidationResult.Empty,
        is UiSoundUuidValidationResult.Valid,
        -> null
    }

    val sourceSubtitle = when (effectiveState.source) {
        UiSoundEffectiveSource.PARENT_MUTED -> stringResource(R.string.sound_ui_source_parent_muted)

        UiSoundEffectiveSource.EVENT_MUTED -> stringResource(R.string.sound_ui_source_muted)

        UiSoundEffectiveSource.CUSTOM_SL_SOUND -> if (!customSoundName.isNullOrBlank()) {
            stringResource(R.string.sound_ui_source_custom_named, customSoundName)
        } else {
            stringResource(R.string.sound_ui_source_custom)
        }

        UiSoundEffectiveSource.SILENT_NOTIFICATION_TONE ->
            stringResource(R.string.sound_ui_source_silent_notification_tone)

        UiSoundEffectiveSource.ANDROID_TONE -> stringResource(R.string.sound_ui_source_android_tone)

        UiSoundEffectiveSource.DEFAULT_CHIME -> stringResource(R.string.sound_ui_source_default_chime)
    }

    val eventTitle = stringResource(effect.labelRes())

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sound_ui_event_card_$tagSuffix"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .linkpointHeading()
                        .linkpointExpandableSemantics(
                            expanded = expanded,
                            role = Role.Button,
                        )
                        .themedAudioClickable(
                            role = Role.Button,
                            sound = if (!expanded) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF,
                            onClick = onToggleExpand,
                        )
                        .testTag("sound_ui_event_header_$tagSuffix"),
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                    ) {
                        Text(
                            text = eventTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = sourceSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("sound_ui_event_source_$tagSuffix"),
                        )
                    }
                    Icon(
                        imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                ThemedIconButton(
                    onClick = onPreview,
                    enabled = effectiveState.canPreview,
                    // ui-audio-quiet: sound preview button avoids masking the previewed UI sound
                    playInteractionSound = false,
                    modifier = Modifier
                        .defaultMinSize(48.dp, 48.dp)
                        .testTag("sound_ui_event_preview_$tagSuffix"),
                ) {
                    Icon(
                        imageVector = if (effectiveState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                        contentDescription = stringResource(R.string.sound_ui_event_preview_cd, eventTitle),
                    )
                }
                ThemedSwitch(
                    checked = effectiveState.perEventEnabled,
                    enabled = effectiveState.parentEnabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier
                        .semantics { contentDescription = eventTitle }
                        .testTag("sound_ui_event_switch_$tagSuffix"),
                )
            }

            if (expanded) {
                ThemedHorizontalDivider()
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    ThemedButton(
                        onClick = onPickFromInventory,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sound_ui_event_pick_$tagSuffix"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Inventory.Folder,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(FeatureSocialR.string.sound_ui_pick_from_inventory))
                    }
                    ThemedButton(
                        onClick = onPreview,
                        enabled = effectiveState.canPreview,
                        variant = ThemedButtonVariant.TONAL,
                        // ui-audio-quiet: sound preview button avoids masking the previewed UI sound
                        playInteractionSound = false,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sound_ui_event_expanded_preview_$tagSuffix"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Media.Play,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(R.string.sound_ui_preview_button))
                    }
                    ThemedButton(
                        onClick = {
                            uuidDraft = ""
                            onReset()
                        },
                        enabled = customUuid != null || !effectiveState.perEventEnabled || uuidDraft.isNotBlank(),
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sound_ui_event_reset_$tagSuffix"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.ResetUndo,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(R.string.sound_ui_reset_button))
                    }
                }
                ManualUuidDisclosure(
                    expanded = showManualUuid,
                    onExpandedChange = { showManualUuid = it },
                    hasError = errorText != null,
                    toggleTestTag = "sound_ui_event_manual_uuid_toggle_$tagSuffix",
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                        verticalAlignment = Alignment.Top,
                    ) {
                        ThemedTextField(
                            value = uuidDraft,
                            onValueChange = { next ->
                                uuidDraft = next
                                when (val result = UiSoundUuidValidator.validateInput(next)) {
                                    UiSoundUuidValidationResult.Empty -> onCommitUuid(null)

                                    is UiSoundUuidValidationResult.Valid -> onCommitUuid(result.uuid)

                                    is UiSoundUuidValidationResult.InvalidFormat,
                                    is UiSoundUuidValidationResult.SentinelUuid,
                                    -> Unit
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sound_ui_event_uuid_$tagSuffix"),
                            label = { Text(stringResource(R.string.sound_ui_uuid_field_label)) },
                            placeholder = { Text(stringResource(R.string.sound_ui_uuid_field_placeholder)) },
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = LocalLinkpointLook.current.monoFontFamily,
                            ),
                            singleLine = true,
                            isError = errorText != null,
                            errorMessage = errorText,
                        )
                        val copyableUuid = (validation as? UiSoundUuidValidationResult.Valid)?.uuid?.toString()
                        ThemedIconButton(
                            onClick = { if (copyableUuid != null) onCopyUuid(copyableUuid) },
                            enabled = copyableUuid != null,
                            modifier = Modifier
                                .defaultMinSize(48.dp, 48.dp)
                                .testTag("sound_ui_event_copy_$tagSuffix"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Copy,
                                contentDescription = stringResource(R.string.sound_ui_copy_uuid_cd),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun UiSoundInventoryPickerDialog(
    host: ViewerHost,
    effect: UiSoundEffect? = null,
    onSelectSound: (UUID) -> Unit,
    onDismiss: () -> Unit,
    subtitleOverride: String? = null,
    onSelectSoundWithName: ((UUID, String) -> Unit)? = null,
    filterDispatcher: CoroutineDispatcher = Dispatchers.Default,
    onFetchFolders: suspend (List<UUID>) -> Unit = { folderIds ->
        val _ = host.session.fetchInventoryFoldersBatch(folderIds, requireAllRequested = false)
    },
) {
    ThemedDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.sound_ui_picker_title),
        subtitle = subtitleOverride ?: effect?.let { stringResource(it.labelRes()) },
        scrollableBody = false,
        compactBodyHeaderReserve = 96.dp,
        closeTestTag = "sound_ui_picker_close",
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(UiComponentsR.string.action_close))
            }
        },
        content = {
            RlvaInventoryGate(
                host = host,
                title = stringResource(R.string.sound_ui_picker_title),
                lockedTestTag = "sound_ui_picker_rlva_locked",
            ) {
                UiSoundInventoryPickerUnlockedContent(
                    host = host,
                    onSelectSound = onSelectSound,
                    onSelectSoundWithName = onSelectSoundWithName,
                    filterDispatcher = filterDispatcher,
                    onFetchFolders = onFetchFolders,
                )
            }
        },
    )
}

@Composable
private fun UiSoundInventoryPickerUnlockedContent(
    host: ViewerHost,
    onSelectSound: (UUID) -> Unit,
    onSelectSoundWithName: ((UUID, String) -> Unit)?,
    filterDispatcher: CoroutineDispatcher,
    onFetchFolders: suspend (List<UUID>) -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    val crawlProgress by host.session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val previewingSoundId by host.inventorySoundPreview.playingSoundId.collectAsStateWithLifecycle()
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    var query by rememberSaveable { mutableStateOf("") }
    var filteredSounds by remember { mutableStateOf<List<InventoryItem>>(emptyList()) }
    var hasLoadedSounds by remember { mutableStateOf(false) }
    var lastAsyncQuery by remember { mutableStateOf(query) }
    val filterGeneration = remember { AtomicInteger(0) }

    DisposableEffect(Unit) {
        onDispose {
            host.inventorySoundPreview.stop()
        }
    }

    LaunchedEffect(inventory.folders.size) {
        val soundFolderIds = inventory.folders.values
            .filter { it.typeDefault == InventoryActionLogic.ASSET_SOUND && it.id !in inventory.loaded }
            .map { it.id }
        if (soundFolderIds.isNotEmpty()) {
            try {
                onFetchFolders(soundFolderIds)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort folder load; already-loaded sound items remain selectable.
            }
        }
    }

    LaunchedEffect(inventory.items, query, activeLocale, filterDispatcher) {
        // Claim the generation up front so an older in-flight filter can
        // never publish after this effect has started.
        val generation = filterGeneration.incrementAndGet()
        val queryChanged = query != lastAsyncQuery
        lastAsyncQuery = query
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = queryChanged,
            isCrawling = crawlProgress.isCrawling,
            hasPreviousResult = hasLoadedSounds,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        // Run the filter to completion even if this effect is restarted by
        // a fresh inventory emission while it is in flight so rapid crawl
        // waves cannot starve the first rendered sound list.
        val filtered = withContext(NonCancellable) {
            UiSoundInventoryPickerLogic.collectSoundItemsOffMainThread(
                items = inventory.items,
                query = query,
                locale = activeLocale,
                dispatcher = filterDispatcher,
            )
        }
        if (filterGeneration.get() == generation) {
            filteredSounds = filtered
            hasLoadedSounds = true
        }
    }

    val currentFilteredSounds = filteredSounds

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        ThemedSearchTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sound_ui_picker_search"),
            accessibilityLabel = stringResource(R.string.sound_ui_picker_search_placeholder),
            placeholder = { Text(stringResource(R.string.sound_ui_picker_search_placeholder)) },
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.Search,
                    contentDescription = null,
                )
            },
            singleLine = true,
        )

        if (currentFilteredSounds.isEmpty()) {
            LinkpointStateBlock(
                kind = StateBlockKind.EMPTY,
                message = stringResource(R.string.sound_ui_picker_empty),
                scrollable = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sound_ui_picker_empty"),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .adaptiveDialogListHeight(columnScope = this, unifiedScrollMaxHeight = 360.dp)
                    .testTag("sound_ui_picker_list"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.compactCardStackSpacing),
            ) {
                items(
                    items = currentFilteredSounds,
                    key = { item -> item.id.toString() },
                ) { item ->
                    val assetId = item.assetId ?: return@items
                    val isPreviewing = previewingSoundId == assetId
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sound_ui_picker_item_$assetId"),
                    ) {
                        AdaptiveContentActionRow(
                            horizontalSpacing = density.compactSpacing,
                            content = {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                                ) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = assetId.toString(),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            actions = {
                                ThemedIconButton(
                                    onClick = {
                                        if (isPreviewing) {
                                            host.inventorySoundPreview.stop()
                                        } else {
                                            host.stopNotificationTonePreview()
                                            val _ = host.inventorySoundPreview.play(assetId)
                                        }
                                    },
                                    // ui-audio-quiet: sound picker preview button avoids masking the previewed asset
                                    playInteractionSound = false,
                                    modifier = Modifier
                                        .defaultMinSize(48.dp, 48.dp)
                                        .testTag("sound_ui_picker_preview_$assetId"),
                                ) {
                                    Icon(
                                        imageVector = if (isPreviewing) LinkpointIcons.Media.Stop else LinkpointIcons.Media.Play,
                                        contentDescription = if (isPreviewing) {
                                            stringResource(R.string.sound_ui_picker_stop_preview_cd)
                                        } else {
                                            stringResource(R.string.sound_ui_picker_preview_cd, item.name)
                                        },
                                    )
                                }
                                ThemedButton(
                                    onClick = {
                                        host.inventorySoundPreview.stop()
                                        onSelectSoundWithName?.invoke(assetId, item.name)
                                        onSelectSound(assetId)
                                    },
                                    variant = ThemedButtonVariant.TONAL,
                                    modifier = Modifier.testTag("sound_ui_picker_select_$assetId"),
                                ) {
                                    Text(stringResource(R.string.sound_ui_picker_select))
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SoundAlertsTabContent(host: ViewerHost) {
    ResponsiveLazyColumn(
        modifier = Modifier.fillMaxSize(),
        listModifier = Modifier.testTag("sound_alerts_list"),
        maxWidth = 760.dp,
        applyShellOverlayBottomPadding = true,
    ) {
        item(key = SOUND_NOTIFICATIONS_PANEL_KEY) {
            NotificationAlertsAndTonesPanel(host = host)
        }
        item(key = "spoken_readout") {
            SpokenReadoutPanel(host = host)
        }
    }
}

@Composable
internal fun SpatialAndRadarControlsSection(
    cfg: AudioSettings,
    spatialStatus: app.linkpoint.viewer.audio.SpatializerStatus,
    host: ViewerHost,
) {
    var expanded by rememberSaveable {
        mutableStateOf(isSoundControlsSectionDefaultExpanded(SoundControlsSectionIds.LOCAL_3D_SPATIAL_RADAR))
    }
    val defaults = remember { AudioSettings() }
    val hasSpatialOverride = cfg.headTrackedSpatialAudio != defaults.headTrackedSpatialAudio ||
        cfg.environmentAcousticsEnabled != defaults.environmentAcousticsEnabled ||
        cfg.soundRadarMode != defaults.soundRadarMode ||
        cfg.rolloffFactor != defaults.rolloffFactor ||
        cfg.underwaterRolloffFactor != defaults.underwaterRolloffFactor ||
        cfg.dopplerFactor != defaults.dopplerFactor
    ThemedAccordionSection(
        title = stringResource(R.string.world_sound_head_tracked_spatial_audio),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        hasActiveOverride = hasSpatialOverride,
        activeBadgeTestTag = "sound_spatial_radar_accordion_override_badge",
        modifier = Modifier.testTag("sound_spatial_radar_accordion"),
    ) {
        val density = LocalLinkpointDensity.current
        val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
        val multiplierTemplate = stringResource(R.string.settings_controls_unit_multiplier)
        val spatialStatusSummary =
            when {
                !spatialStatus.supportedByOs -> stringResource(R.string.world_sound_spatial_status_unsupported)

                !cfg.headTrackedSpatialAudio && spatialStatus.isHeadTrackerAvailable ->
                    stringResource(R.string.world_sound_spatial_status_disabled_earbuds_ready)

                !cfg.headTrackedSpatialAudio -> stringResource(R.string.world_sound_spatial_status_disabled)

                spatialStatus.isActive -> stringResource(R.string.world_sound_spatial_status_active)

                spatialStatus.isAvailable && !spatialStatus.isEnabled ->
                    stringResource(R.string.world_sound_spatial_status_system_disabled)

                else -> stringResource(R.string.world_sound_spatial_status_no_head_tracker)
            }
        app.linkpoint.viewer.ui.components.ThemedSwitchRow(
            title = stringResource(R.string.world_sound_head_tracked_spatial_audio),
            summary = spatialStatusSummary,
            checked = cfg.headTrackedSpatialAudio,
            onCheckedChange = { on -> host.setAudio { it.copy(headTrackedSpatialAudio = on) } },
            modifier = Modifier.testTag("sound_head_tracked_spatial_switch"),
        )
        app.linkpoint.viewer.ui.components.ThemedSwitchRow(
            title = stringResource(R.string.world_sound_environment_acoustics),
            summary = stringResource(R.string.world_sound_environment_acoustics_summary),
            checked = cfg.environmentAcousticsEnabled,
            onCheckedChange = { on -> host.setAudio { it.copy(environmentAcousticsEnabled = on) } },
            modifier = Modifier.testTag("sound_environment_acoustics_switch"),
        )
        ThemedLabeledSlider(
            label = stringResource(R.string.world_sound_rolloff_factor),
            value = cfg.effectiveRolloffFactor,
            onValueChange = { v -> host.setAudio { it.copy(rolloffFactor = v) } },
            valueRange = AudioSettings.MIN_ROLLOFF_FACTOR..AudioSettings.MAX_ROLLOFF_FACTOR,
            enabled = cfg.effectiveSoundOn,
            valueFormatter = { v -> LocaleFormatters.formatMultiplier(v, template = multiplierTemplate, locale = activeLocale) },
            sliderModifier = Modifier.testTag("sound_rolloff_factor_slider"),
        )
        ThemedLabeledSlider(
            label = stringResource(R.string.world_sound_underwater_rolloff_factor),
            value = cfg.effectiveUnderwaterRolloffFactor,
            onValueChange = { v -> host.setAudio { it.copy(underwaterRolloffFactor = v) } },
            valueRange = AudioSettings.MIN_UNDERWATER_ROLLOFF_FACTOR..AudioSettings.MAX_UNDERWATER_ROLLOFF_FACTOR,
            enabled = cfg.effectiveSoundOn,
            valueFormatter = { v -> LocaleFormatters.formatMultiplier(v, template = multiplierTemplate, locale = activeLocale) },
            sliderModifier = Modifier.testTag("sound_underwater_rolloff_factor_slider"),
        )
        ThemedLabeledSlider(
            label = stringResource(R.string.world_sound_doppler_factor),
            value = cfg.effectiveDopplerFactor,
            onValueChange = { v -> host.setAudio { it.copy(dopplerFactor = v) } },
            valueRange = AudioSettings.MIN_DOPPLER_FACTOR..AudioSettings.MAX_DOPPLER_FACTOR,
            enabled = cfg.effectiveSoundOn,
            valueFormatter = { v -> LocaleFormatters.formatMultiplier(v, template = multiplierTemplate, locale = activeLocale) },
            sliderModifier = Modifier.testTag("sound_doppler_factor_slider"),
        )
        SoundScreenBeatHapticsControls(host.haptics)
        SoundRadarModeSelector(
            selectedMode = cfg.soundRadarMode,
            onSelectMode = { mode -> host.setAudio { it.copy(soundRadarMode = mode) } },
            tagPrefix = "sound_radar_mode",
            showSummary = true,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            app.linkpoint.viewer.ui.components.ThemedChip(
                label = stringResource(R.string.world_sound_stereo_test),
                icon = LinkpointIcons.Media.AudioEqualizer,
                enabled = cfg.effectiveSoundOn,
                // ui-audio-quiet: stereo pan test chip avoids masking the stereo test tone
                playInteractionSound = false,
                onClick = { host.soundController.playStereoPanTest() },
                modifier = Modifier.testTag("sound_test_stereo"),
            )
        }
    }
}
