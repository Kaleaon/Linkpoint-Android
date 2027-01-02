package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.maxAllowedTextureDimension
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.GraphicsPresetMatching
import app.linkpoint.viewer.world.RenderSettingBounds
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Single-screen bottom sheet for saving, updating, pausing, and deleting a per-parcel venue
 * profile in one tap, adapted from the approved Stitch Venue Profile Bottom Sheet design.
 */
@Composable
fun ParcelVenueProfileSheet(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    val venueState by host.parcelVenueProfileState.collectAsStateWithLifecycle()
    val drawDistance by host.drawDistanceMeters.collectAsStateWithLifecycle()
    val maxComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val audioCfg by host.audioSettings.collectAsStateWithLifecycle()
    val voiceMuted by host.session.voice.microphoneMuted.collectAsStateWithLifecycle()
    val miniMapState by host.miniMapState.collectAsStateWithLifecycle()
    val cellularSaverActive by host.cellularDataSaverActive.collectAsStateWithLifecycle()
    val batterySaverActive by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val thermalLimited by host.displayPowerThermalLimited.collectAsStateWithLifecycle(
        initialValue = host.isDisplayPowerThermalLimited,
    )
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val graphicsSnapshot by host.graphicsQualitySnapshot.collectAsStateWithLifecycle()
    val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()
    val governorPriority by host.governorDegradationPriority.collectAsStateWithLifecycle()
    val renderFriendsOnly by host.renderFriendsOnly.collectAsStateWithLifecycle()

    val savedProfile = venueState.savedProfile
    val currentLocation = venueState.currentLocation
    val parcelName = currentLocation?.parcel?.name?.takeIf { it.isNotBlank() }
        ?: savedProfile?.parcelName?.takeIf { it.isNotBlank() }
        ?: "—"
    val regionName = currentLocation?.regionName?.takeIf { it.isNotBlank() }
        ?: savedProfile?.regionName?.takeIf { it.isNotBlank() }
        ?: "—"
    val subtitleText = if (parcelName == "—" && regionName == "—") {
        "—"
    } else if (regionName == "—") {
        parcelName
    } else {
        stringResource(ViewerResourceBridge.stringResByName("venue_profile_location_subtitle"), parcelName, regionName)
    }

    val savedProfileStableId = savedProfile?.key?.stableId
    val savedProfileAutoRevert = savedProfile?.autoRevertOnExit
    val savedProfileUpdatedAtEpochMs = savedProfile?.updatedAtEpochMs
    var draftAutoRevert by remember(savedProfileStableId, savedProfileAutoRevert) {
        mutableStateOf(savedProfileAutoRevert ?: true)
    }
    var justSaved by remember(savedProfileUpdatedAtEpochMs) { mutableStateOf(false) }
    var pendingDeleteProfile by remember { mutableStateOf(false) }

    val maxAllowedTextureDimension = host.maxAllowedTextureDimension
    val matchedPreset = remember(graphicsSnapshot, renderBackendStatus.activeBackend, maxAllowedTextureDimension) {
        GraphicsPresetMatching.matchingWorldPreset(
            snapshot = graphicsSnapshot,
            activeBackend = renderBackendStatus.activeBackend,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
        )
    }
    val graphicsPresetLabel = matchedPreset?.let { stringResource(it.shortLabelRes) }
        ?: stringResource(FeatureSocialR.string.venue_profile_graphics_custom)
    val graphicsSummary = stringResource(
        FeatureSocialR.string.venue_profile_graphics_value,
        graphicsPresetLabel,
        drawDistance.roundToInt(),
    )
    val complexitySummary = if (maxComplexity <= 0) {
        stringResource(FeatureSocialR.string.venue_profile_complexity_unlimited)
    } else {
        stringResource(FeatureSocialR.string.venue_profile_complexity_k_arc, (maxComplexity / 1000).coerceAtLeast(1))
    }
    val avatarBudgetParts = buildList {
        when {
            graphicsSnapshot.maxNonImpostorAvatars == RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED ->
                add(stringResource(FeatureSocialR.string.venue_profile_avatar_budgets_non_impostor_unlimited))

            graphicsSnapshot.maxNonImpostorAvatars > 0 ->
                add(
                    pluralStringResource(
                        FeatureSocialR.plurals.venue_profile_avatar_budgets_non_impostor_cap,
                        graphicsSnapshot.maxNonImpostorAvatars,
                        graphicsSnapshot.maxNonImpostorAvatars,
                    ),
                )
        }
        if (graphicsSnapshot.avatarDrawDistanceMeters > 0f) {
            add(
                stringResource(
                    FeatureSocialR.string.venue_profile_avatar_budgets_draw,
                    graphicsSnapshot.avatarDrawDistanceMeters.roundToInt(),
                ),
            )
        }
        if (graphicsSnapshot.avatarLodFactor > 0f) {
            add(
                stringResource(
                    FeatureSocialR.string.venue_profile_avatar_budgets_lod,
                    formatCompactFactor(graphicsSnapshot.avatarLodFactor),
                ),
            )
        }
        if (graphicsSnapshot.avatarPbrMaterialsMode != AvatarPbrMaterialsMode.MATCH_WORLD) {
            add(
                stringResource(
                    FeatureSocialR.string.venue_profile_avatar_budgets_pbr,
                    stringResource(graphicsSnapshot.avatarPbrMaterialsMode.shortLabelRes),
                ),
            )
        }
        when {
            graphicsSnapshot.maxAttachmentsPerAvatar == RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED ->
                add(stringResource(FeatureSocialR.string.venue_profile_avatar_budgets_attachments_unlimited))

            graphicsSnapshot.maxAttachmentsPerAvatar > 0 ->
                add(
                    pluralStringResource(
                        FeatureSocialR.plurals.venue_profile_avatar_budgets_attachments_cap,
                        graphicsSnapshot.maxAttachmentsPerAvatar,
                        graphicsSnapshot.maxAttachmentsPerAvatar,
                    ),
                )
        }
        if (abs(graphicsSnapshot.avatarPhysicsDetail - RenderSettingBounds.DEFAULT_AVATAR_PHYSICS_DETAIL) >= 0.01f) {
            add(
                stringResource(
                    FeatureSocialR.string.venue_profile_avatar_budgets_physics,
                    (graphicsSnapshot.avatarPhysicsDetail * 100f).roundToInt().coerceIn(0, 100),
                ),
            )
        }
        if (!graphicsSnapshot.gpuSkinningEnabled) {
            add(stringResource(FeatureSocialR.string.venue_profile_avatar_budgets_cpu_skinning))
        }
    }
    val avatarBudgetsSummary = if (avatarBudgetParts.isEmpty()) {
        stringResource(FeatureSocialR.string.venue_profile_avatar_budgets_default)
    } else {
        avatarBudgetParts.joinToString(separator = " · ")
    }
    val governorPrioritySummary = when (governorPriority) {
        GovernorDegradationPriority.BALANCED ->
            stringResource(UiComponentsR.string.settings_graphics_governor_priority_balanced)

        GovernorDegradationPriority.PROTECT_AVATARS ->
            stringResource(UiComponentsR.string.settings_graphics_governor_priority_protect_avatars)

        GovernorDegradationPriority.PROTECT_WORLD ->
            stringResource(UiComponentsR.string.settings_graphics_governor_priority_protect_world)
    }
    val friendsOnlySummary = stringResource(
        if (renderFriendsOnly) {
            FeatureSocialR.string.venue_profile_state_on
        } else {
            FeatureSocialR.string.venue_profile_state_off
        },
    )
    val musicSummary = if (audioCfg.musicOn) {
        stringResource(
            FeatureSocialR.string.venue_profile_music_on_value,
            (audioCfg.musicVolume * 100f).roundToInt().coerceIn(0, 100),
        )
    } else {
        stringResource(FeatureSocialR.string.venue_profile_state_off)
    }
    val mediaStateLabel = stringResource(
        if (audioCfg.mediaOn) FeatureSocialR.string.venue_profile_state_on else FeatureSocialR.string.venue_profile_state_off,
    )
    val voiceStateLabel = stringResource(
        if (voiceMuted) FeatureSocialR.string.venue_profile_voice_muted else FeatureSocialR.string.venue_profile_voice_active,
    )
    val mediaAndVoiceSummary = stringResource(
        FeatureSocialR.string.venue_profile_media_voice_value,
        mediaStateLabel,
        voiceStateLabel,
    )
    val minimapSummary = stringResource(
        if (miniMapState.visible) FeatureSocialR.string.venue_profile_minimap_shown else FeatureSocialR.string.venue_profile_minimap_hidden,
    )
    val deviceLimitsActive = cellularSaverActive ||
        batterySaverActive ||
        thermalLimited ||
        deviceTier == DeviceTier.CONSTRAINED
    val canSave = currentLocation?.parcel != null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = densityTokens.microSpacing, vertical = densityTokens.microSpacing)
            .testTag("venue_profile_sheet"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("venue_profile_sheet_title")),
                    style = MaterialTheme.typography.headlineSmall,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("venue_profile_location_subtitle"),
                )
            }
            val closeCd = stringResource(FeatureSocialR.string.venue_profile_close_cd)
            ThemedIconButton(
                onClick = onClose,
                minSize = 48.dp,
                modifier = Modifier
                    .semantics { contentDescription = closeCd }
                    .testTag("venue_profile_close_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = null,
                )
            }
        }

        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("venue_profile_summary_card"),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                VenueProfileSummaryRow(
                    label = stringResource(FeatureSocialR.string.venue_profile_row_graphics),
                    value = graphicsSummary,
                    valueTag = "venue_profile_value_graphics",
                )
                ThemedHorizontalDivider()
                VenueProfileSummaryRow(
                    label = stringResource(FeatureSocialR.string.venue_profile_row_complexity),
                    value = complexitySummary,
                    valueTag = "venue_profile_value_complexity",
                )
                ThemedHorizontalDivider()
                VenueProfileSummaryRow(
                    label = stringResource(FeatureSocialR.string.venue_profile_row_avatar_budgets),
                    value = avatarBudgetsSummary,
                    valueTag = "venue_profile_value_avatar_budgets",
                    maxValueLines = 2,
                )
                ThemedHorizontalDivider()
                VenueProfileSummaryRow(
                    label = stringResource(FeatureSocialR.string.venue_profile_row_governor_priority),
                    value = governorPrioritySummary,
                    valueTag = "venue_profile_value_governor_priority",
                )
                ThemedHorizontalDivider()
                VenueProfileSummaryRow(
                    label = stringResource(FeatureSocialR.string.venue_profile_row_friends_only),
                    value = friendsOnlySummary,
                    valueTag = "venue_profile_value_friends_only",
                )
                ThemedHorizontalDivider()
                VenueProfileSummaryRow(
                    label = stringResource(FeatureSocialR.string.venue_profile_row_music),
                    value = musicSummary,
                    valueTag = "venue_profile_value_music",
                )
                ThemedHorizontalDivider()
                VenueProfileSummaryRow(
                    label = stringResource(FeatureSocialR.string.venue_profile_row_media),
                    value = mediaAndVoiceSummary,
                    valueTag = "venue_profile_value_media",
                )
                ThemedHorizontalDivider()
                VenueProfileSummaryRow(
                    label = stringResource(FeatureSocialR.string.venue_profile_row_minimap),
                    value = minimapSummary,
                    valueTag = "venue_profile_value_minimap",
                )
            }
        }

        if (deviceLimitsActive || venueState.clampedByDeviceLimits) {
            Text(
                text = stringResource(FeatureSocialR.string.venue_profile_device_caps_note),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("venue_profile_device_caps_note"),
            )
        }

        ThemedSwitchRow(
            title = stringResource(FeatureSocialR.string.venue_profile_auto_revert_title),
            summary = stringResource(FeatureSocialR.string.venue_profile_auto_revert_summary),
            checked = draftAutoRevert,
            onCheckedChange = { enabled ->
                draftAutoRevert = enabled
                if (savedProfile != null) {
                    host.setCurrentParcelVenueAutoRevert(enabled)
                }
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 56.dp)
                .testTag("venue_profile_auto_revert_switch"),
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = {
                    val saved = host.saveCurrentParcelVenueProfile(autoRevertOnExit = draftAutoRevert)
                    if (saved != null) {
                        justSaved = true
                    }
                },
                enabled = canSave,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("venue_profile_save_button"),
            ) {
                Text(
                    text = when {
                        justSaved -> stringResource(FeatureSocialR.string.venue_profile_saved_confirmation)
                        savedProfile != null -> stringResource(FeatureSocialR.string.venue_profile_update_button)
                        else -> stringResource(ViewerResourceBridge.stringResByName("venue_profile_save_button"))
                    },
                )
            }

            if (savedProfile != null) {
                ThemedFlowActionRow(
                    horizontalSpacing = densityTokens.listSpacing,
                    verticalSpacing = densityTokens.compactSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = { host.setCurrentParcelVenueProfilePaused(!savedProfile.paused) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("venue_profile_pause_button"),
                    ) {
                        Text(
                            text = stringResource(
                                if (savedProfile.paused) {
                                    FeatureSocialR.string.venue_profile_resume_button
                                } else {
                                    ViewerResourceBridge.stringResByName("venue_profile_pause_button")
                                },
                            ),
                        )
                    }
                    ThemedButton(
                        onClick = { pendingDeleteProfile = true },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("venue_profile_delete_button"),
                    ) {
                        Text(text = stringResource(FeatureSocialR.string.venue_profile_reset_button))
                    }
                }
            }
        }
        Spacer(Modifier.height(densityTokens.microSpacing))
    }

    if (pendingDeleteProfile && savedProfile != null) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureSocialR.string.venue_profile_delete_confirm_title),
            message = stringResource(FeatureSocialR.string.venue_profile_delete_confirm_message, parcelName),
            confirmLabel = stringResource(FeatureSocialR.string.venue_profile_delete_confirm_action),
            onConfirm = {
                pendingDeleteProfile = false
                host.deleteCurrentParcelVenueProfile()
                justSaved = false
            },
            onDismiss = { pendingDeleteProfile = false },
            confirmTestTag = "venue_profile_delete_confirm",
            dismissTestTag = "venue_profile_delete_dismiss",
        )
    }
}

internal fun formatCompactFactor(
    factor: Float,
    locale: Locale = LocaleFormatters.defaultLocale(),
): String = LocaleFormatters.formatTrimmedDecimal(
    value = factor.toDouble(),
    maxDecimals = 2,
    locale = locale,
)

@Composable
private fun VenueProfileSummaryRow(
    label: String,
    value: String,
    valueTag: String,
    maxValueLines: Int = 1,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    val fontScale = currentEffectiveFontScale()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val stackValue = shouldStackDebugSettingValue(
            availableWidth = maxWidth,
            effectiveFontScale = fontScale,
        )
        if (stackValue) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                    maxLines = maxOf(2, maxValueLines),
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(valueTag),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(densityTokens.listSpacing))
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                    textAlign = TextAlign.End,
                    maxLines = maxValueLines,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (maxValueLines > 1) {
                        Modifier
                            .weight(1.4f, fill = false)
                            .testTag(valueTag)
                    } else {
                        Modifier.testTag(valueTag)
                    },
                )
            }
        }
    }
}

/**
 * Compact venue profile management card embedded inside [QuickPrefsDrawer] for one-tap
 * save, update, pause/resume, and delete actions.
 */
@Composable
fun ParcelVenueQuickPrefsCard(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointDensity.current
    val venueState by host.parcelVenueProfileState.collectAsStateWithLifecycle()
    val savedProfile = venueState.savedProfile
    var pendingDeleteProfile by remember { mutableStateOf(false) }
    val currentParcel = venueState.currentLocation?.parcel
    val parcelLabel = currentParcel?.name?.takeIf { it.isNotBlank() }
        ?: savedProfile?.parcelName?.takeIf { it.isNotBlank() }
        ?: "—"
    val statusText = when {
        savedProfile == null -> stringResource(FeatureSocialR.string.venue_profile_quick_prefs_unsaved)
        savedProfile.paused -> stringResource(FeatureSocialR.string.venue_profile_quick_prefs_paused)
        venueState.isProfileApplied -> stringResource(FeatureSocialR.string.venue_profile_quick_prefs_active)
        else -> stringResource(FeatureSocialR.string.venue_profile_quick_prefs_saved)
    }

    ThemedAccordionBodyContainer(
        containerColor = LocalLinkpointLook.current.cardSurface,
        modifier = modifier
            .fillMaxWidth()
            .testTag("quick_prefs_venue_profile_card"),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.LandmarkPin,
                        contentDescription = null,
                        tint = if (savedProfile != null && !savedProfile.paused) contentCs.primary else contentCs.onSurfaceVariant,
                    )
                    Column {
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("venue_profile_sheet_title")),
                            style = MaterialTheme.typography.titleSmall,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = parcelLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (savedProfile != null && !savedProfile.paused) contentCs.primary else contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("quick_prefs_venue_profile_status"),
                )
            }

            ThemedFlowActionRow(
                horizontalSpacing = densityTokens.listSpacing,
                verticalSpacing = densityTokens.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = { val _ = host.saveCurrentParcelVenueProfile() },
                    enabled = currentParcel != null,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("quick_prefs_venue_save_button"),
                ) {
                    Text(
                        text = stringResource(
                            if (savedProfile != null) {
                                FeatureSocialR.string.venue_profile_update_button
                            } else {
                                ViewerResourceBridge.stringResByName("venue_profile_save_button")
                            },
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (savedProfile != null) {
                    ThemedButton(
                        onClick = { host.setCurrentParcelVenueProfilePaused(!savedProfile.paused) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("quick_prefs_venue_pause_button"),
                    ) {
                        Text(
                            text = stringResource(
                                if (savedProfile.paused) {
                                    FeatureSocialR.string.venue_profile_resume_button
                                } else {
                                    ViewerResourceBridge.stringResByName("venue_profile_pause_button")
                                },
                            ),
                        )
                    }
                    ThemedIconButton(
                        onClick = { pendingDeleteProfile = true },
                        minSize = 48.dp,
                        modifier = Modifier.testTag("quick_prefs_venue_delete_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.DeleteOutline,
                            contentDescription = stringResource(FeatureSocialR.string.venue_profile_delete_cd),
                        )
                    }
                }
            }
        }
    }

    if (pendingDeleteProfile && savedProfile != null) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureSocialR.string.venue_profile_delete_confirm_title),
            message = stringResource(FeatureSocialR.string.venue_profile_delete_confirm_message, parcelLabel),
            confirmLabel = stringResource(FeatureSocialR.string.venue_profile_delete_confirm_action),
            onConfirm = {
                pendingDeleteProfile = false
                host.deleteCurrentParcelVenueProfile()
            },
            onDismiss = { pendingDeleteProfile = false },
            confirmTestTag = "quick_prefs_venue_delete_confirm",
            dismissTestTag = "quick_prefs_venue_delete_dismiss",
        )
    }
}
