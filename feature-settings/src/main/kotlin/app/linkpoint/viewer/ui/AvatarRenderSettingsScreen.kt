package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.AvatarOverrideCodec
import app.linkpoint.viewer.data.AvatarOverrideRecord
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

private enum class AvatarRenderFilter {
    ALL,
    ALWAYS_RENDER,
    JELLYDOLL,
}

private data class AvatarRenderDisplayRow(
    val record: AvatarOverrideRecord,
    val displayName: String,
    val isFriend: Boolean,
    val lruIndex: Int,
)

@Composable
fun AvatarRenderSettingsScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val alwaysShowFriends by host.alwaysShowFriends.collectAsStateWithLifecycle()
    val renderFriendsOnly by host.renderFriendsOnly.collectAsStateWithLifecycle()
    val maxArc by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val maxNonImpostorAvatars by host.maxNonImpostorAvatars.collectAsStateWithLifecycle()
    val avatarLodFactor by host.avatarLodFactor.collectAsStateWithLifecycle()
    val avatarPbrMaterialsMode by host.avatarPbrMaterialsMode.collectAsStateWithLifecycle()
    val avatarDrawDistanceMeters by host.avatarDrawDistanceMeters.collectAsStateWithLifecycle()
    val maxAttachmentsPerAvatar by host.maxAttachmentsPerAvatar.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val controlCap = rememberGraphicsControlCapabilities(host)
    val effectiveBatterySaver = controlCap.batterySaverEnabled
    val thermalProtectionActive = controlCap.thermalProtectionActive
    val activeGovernorBudget = rememberActiveGovernorBudgetSnapshot(host, controlCap)
    val avatarQualityState = rememberAvatarQualityUiState(
        host = host,
        controlCap = controlCap,
        budget = activeGovernorBudget,
    )
    val avatarQuality = avatarQualityState.resolution
    val activeCrowdBudget = remember(
        controlCap.tierPolicy,
        activeGovernorBudget,
        maxNonImpostorAvatars,
    ) {
        app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy.resolve(
            tierPolicy = controlCap.tierPolicy,
            budget = activeGovernorBudget,
            userMaxNonImpostorAvatars = maxNonImpostorAvatars,
        )
    }
    val effectiveMaxNonImpostors = activeCrowdBudget.maxNonImpostorAvatars
    val maxNonImpostorsCapped = effectiveMaxNonImpostors in 1 until app.linkpoint.core.scene.RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS &&
        (maxNonImpostorAvatars <= 0 || effectiveMaxNonImpostors < maxNonImpostorAvatars)
    val maxNonImpostorsBadgeLabel = controlCap.sliderGovernorBadgeKey(maxNonImpostorsCapped)?.localizedLabel()
    val governorThrottlingActive =
        activeGovernorBudget.tier != app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier.FULL
    val safetyCeilingActive = deviceTier == app.linkpoint.core.DeviceTier.CONSTRAINED ||
        thermalProtectionActive ||
        effectiveBatterySaver ||
        maxNonImpostorsCapped
    val avatarQualitySafetyCeilingActive = deviceTier == app.linkpoint.core.DeviceTier.CONSTRAINED ||
        thermalProtectionActive ||
        effectiveBatterySaver ||
        governorThrottlingActive ||
        avatarQuality.lodClampedBySafetyCeiling ||
        avatarQuality.secondaryMapsClampedBySafetyCeiling ||
        avatarQuality.attachmentsClampedBySafetyCeiling
    val overrideRecords by host.avatarOverrideRecords.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.visibleNearby.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val privacyPolicy = remember(rlvaEnabled, rlvaRestrictions) {
        RlvaPrivacyRedactor.resolve(rlvaEnabled, host.session.rlva)
    }

    var search by rememberSaveable { mutableStateOf("") }
    var activeFilter by rememberSaveable { mutableStateOf(AvatarRenderFilter.ALL) }
    var showAddResidentPicker by remember { mutableStateOf(false) }
    var showClearAllConfirm by remember { mutableStateOf(false) }

    val friendIds = remember(friends) { friends.mapTo(HashSet(friends.size)) { it.id } }
    val friendNames = remember(friends) {
        friends.mapNotNull { f -> f.name?.trim()?.takeIf { it.isNotEmpty() }?.let { f.id to it } }.toMap()
    }
    val nearbyNames = remember(nearby) {
        nearby.mapNotNull { n -> n.name?.trim()?.takeIf { it.isNotEmpty() }?.let { n.id to it } }.toMap()
    }

    LaunchedEffect(overrideRecords, knownNames, friendNames, nearbyNames, privacyPolicy.canShowNames) {
        if (privacyPolicy.hideNames) return@LaunchedEffect
        val missingIds = overrideRecords.values.mapNotNull { rec ->
            val known = knownNames[rec.avatarId]
                ?: friendNames[rec.avatarId]
                ?: nearbyNames[rec.avatarId]
                ?: rec.displayName
            if (known.isNullOrBlank()) rec.avatarId else null
        }
        if (missingIds.isNotEmpty()) {
            host.session.requestAvatarNames(missingIds)
        }
    }

    val allRows = remember(overrideRecords, knownNames, friendNames, nearbyNames, friendIds, privacyPolicy) {
        overrideRecords.values
            .mapIndexed { index, record ->
                val rawName = knownNames[record.avatarId]?.trim()?.takeIf { it.isNotEmpty() && it != "—" }
                    ?: friendNames[record.avatarId]
                    ?: nearbyNames[record.avatarId]
                    ?: record.displayName?.trim()?.takeIf { it.isNotEmpty() && it != "—" }
                    ?: record.avatarId.toString()
                val resolvedName = RlvaPrivacyRedactor.redactResidentName(rawName, privacyPolicy)
                AvatarRenderDisplayRow(
                    record = record,
                    displayName = resolvedName,
                    isFriend = record.avatarId in friendIds,
                    lruIndex = index,
                )
            }
            .sortedWith(
                compareByDescending<AvatarRenderDisplayRow> { it.record.updatedAtMs }
                    .thenByDescending { it.lruIndex },
            )
    }

    val alwaysRenderCount = remember(allRows) {
        allRows.count { it.record.override == AvatarRenderOverride.ALWAYS_RENDER }
    }
    val jellyDollCount = remember(allRows) {
        allRows.count { it.record.override == AvatarRenderOverride.ALWAYS_JELLYDOLL }
    }

    val filteredRows = remember(allRows, search, activeFilter) {
        val query = search.trim()
        allRows.filter { row ->
            val matchesFilter = when (activeFilter) {
                AvatarRenderFilter.ALL -> true
                AvatarRenderFilter.ALWAYS_RENDER -> row.record.override == AvatarRenderOverride.ALWAYS_RENDER
                AvatarRenderFilter.JELLYDOLL -> row.record.override == AvatarRenderOverride.ALWAYS_JELLYDOLL
            }
            val matchesQuery = query.isEmpty() ||
                row.displayName.contains(query, ignoreCase = true) ||
                row.record.avatarId.toString().contains(query, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    val friendsSummary = if (maxArc > 0) {
        val arcLabel = "${(maxArc / 1_000f).roundToInt()}k"
        viewerStringResource("avatar_render_settings_always_show_friends_summary", "Prioritize friends in full detail above the %1\$s ARC limit, within active device crowd and safety limits", arcLabel)
    } else {
        viewerStringResource("avatar_render_settings_always_show_friends_summary_unlimited", "Prioritize friends in full detail when the global ARC limit is active, within active device crowd and safety limits")
    }

    ResponsiveScreenContainer(
        modifier = modifier.fillMaxSize(),
        contentModifier = Modifier.testTag("avatar_render_settings_screen"),
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: header and LazyColumn apply their own horizontal/vertical insets
    ) {
        val sectionSpacing = LocalLinkpointDensity.current.sectionSpacing
        val cardPadding = LocalLinkpointDensity.current.cardPadding
        val lookSectionSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val foldFooterIntoList = shouldFoldSettingsFooterIntoList(
                availableHeight = maxHeight,
                effectiveFontScale = currentEffectiveFontScale(),
            )
            val footerBlock: @Composable (Boolean) -> Unit = { pinned ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    ThemedHorizontalDivider()

                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = cs.surfaceContainerLow,
                        contentColor = cs.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("avatar_render_footer"),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (pinned) Modifier.shellOverlayBottomPadding() else Modifier)
                                .padding(horizontal = sectionSpacing, vertical = cardPadding),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            CompositionLocalProvider(
                                LocalShellOverlayInsets provides if (pinned) {
                                    PaddingValues(0.dp)
                                } else {
                                    LocalShellOverlayInsets.current
                                },
                            ) {
                                Text(
                                    text = viewerPluralStringResource(
                                        "avatar_render_settings_footer_count",
                                        "%1\$d of %2\$d override used",
                                        "%1\$d of %2\$d overrides used",
                                        allRows.size,
                                        allRows.size,
                                        AvatarOverrideCodec.MAX_AVATAR_OVERRIDES,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("avatar_render_footer_count"),
                                )
                                ThemedButton(
                                    onClick = { showClearAllConfirm = true },
                                    enabled = allRows.isNotEmpty(),
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("avatar_render_clear_all"),
                                ) {
                                    Text(
                                        text = viewerStringResource("avatar_render_settings_clear_all", "Clear All"),
                                        color = if (allRows.isNotEmpty()) contentCs.error else contentCs.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Column(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("avatar_render_list"),
                    contentPadding = if (foldFooterIntoList) {
                        PaddingValues(vertical = cardPadding).withShellOverlayBottom()
                    } else {
                        PaddingValues(vertical = cardPadding)
                    },
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.sectionCardStackSpacing),
                ) {
                    item(key = "avatar_render_header") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = sectionSpacing)
                                .padding(bottom = lookSectionSpacing),
                            verticalArrangement = Arrangement.spacedBy(lookSectionSpacing),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.End,
                            ) {
                                ThemedButton(
                                    onClick = { showAddResidentPicker = true },
                                    variant = ThemedButtonVariant.TEXT,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("avatar_render_add_resident"),
                                ) {
                                    Text(viewerStringResource("avatar_render_settings_add_resident", "+ Add Resident"))
                                }
                            }

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.sectionCardStackSpacing),
                            ) {
                                MaxNonImpostorAvatarsSliderCard(
                                    maxNonImpostorAvatars = maxNonImpostorAvatars,
                                    onMaxNonImpostorAvatarsChange = host::setMaxNonImpostorAvatars,
                                    safetyCeilingActive = safetyCeilingActive,
                                    sliderTestTag = "avatar_render_max_non_impostor_avatars_slider",
                                    effectiveMaxNonImpostorAvatars = effectiveMaxNonImpostors.takeIf { maxNonImpostorsCapped },
                                    governorBadgeLabel = maxNonImpostorsBadgeLabel,
                                    badgeTestTag = "avatar_render_max_non_impostor_avatars_governor_badge",
                                )

                                AvatarQualityBudgetControls(
                                    avatarLodFactor = avatarLodFactor,
                                    onAvatarLodFactorChange = host::setAvatarLodFactor,
                                    avatarPbrMaterialsMode = avatarPbrMaterialsMode,
                                    onAvatarPbrMaterialsModeChange = host::setAvatarPbrMaterialsMode,
                                    avatarDrawDistanceMeters = avatarDrawDistanceMeters,
                                    onAvatarDrawDistanceMetersChange = host::setAvatarDrawDistanceMeters,
                                    maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
                                    onMaxAttachmentsPerAvatarChange = host::setMaxAttachmentsPerAvatar,
                                    safetyCeilingActive = avatarQualitySafetyCeilingActive,
                                    testTagPrefix = "avatar_render",
                                    avatarQuality = avatarQuality,
                                    requestedAvatarLodFactor = avatarQualityState.requestedAvatarLodFactor,
                                    effectiveWorldDrawDistanceMeters = avatarQualityState.effectiveWorldDrawDistanceMeters,
                                    worldDrawDistanceScaledDown = avatarQualityState.worldDrawDistanceScaledDown,
                                    governorBadgeLabel = controlCap.governorBadgeKey?.localizedLabel(),
                                    pbrAutoDisabledForVulkan = controlCap.pbrAutoDisabledForVulkan,
                                    pbrMaterialsBadgeKey = controlCap.pbrMaterialsBadgeKey,
                                )

                                ThemedCard(
                                    containerColor = cs.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    ThemedSwitchRow(
                                        title = viewerStringResource("avatar_render_settings_show_friends_only_title", "Show Friends Only"),
                                        summary = viewerStringResource("avatar_render_settings_show_friends_only_summary", "Hide non-friend avatars and their attachments while keeping self, friends, and the world visible."),
                                        checked = renderFriendsOnly,
                                        onCheckedChange = host::setRenderFriendsOnly,
                                        modifier = Modifier.testTag("avatar_render_show_friends_only_toggle"),
                                    )
                                }

                                ThemedCard(modifier = Modifier.fillMaxWidth()) {
                                    ThemedSwitchRow(
                                        title = viewerStringResource("avatar_render_settings_always_show_friends_title", "Always show Friends normally"),
                                        summary = friendsSummary,
                                        checked = alwaysShowFriends,
                                        onCheckedChange = host::setAlwaysShowFriends,
                                        modifier = Modifier.testTag("avatar_render_always_show_friends_toggle"),
                                    )
                                }
                            }

                            ThemedSearchTextField(
                                value = search,
                                onValueChange = { search = it },
                                accessibilityLabel = viewerStringResource("avatar_render_settings_search_placeholder", "Search resident name or UUID"),
                                placeholder = {
                                    Text(
                                        text = viewerStringResource("avatar_render_settings_search_placeholder", "Search resident name or UUID"),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Search,
                                        contentDescription = null,
                                    )
                                },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("avatar_render_search"),
                            )

                            ThemedFlowActionRow(
                                modifier = Modifier.selectableGroup(),
                                horizontalSpacing = 8.dp,
                                verticalSpacing = 6.dp,
                            ) {
                                ThemedChip(
                                    selected = activeFilter == AvatarRenderFilter.ALL,
                                    onClick = { activeFilter = AvatarRenderFilter.ALL },
                                    label = { Text(viewerStringResource("avatar_render_settings_filter_all", "All (%1\$d)", allRows.size)) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("avatar_render_filter_all"),
                                )
                                ThemedChip(
                                    selected = activeFilter == AvatarRenderFilter.ALWAYS_RENDER,
                                    onClick = { activeFilter = AvatarRenderFilter.ALWAYS_RENDER },
                                    label = {
                                        Text(
                                            viewerStringResource(
                                                "avatar_render_settings_filter_always_render",
                                                "Always Render (%1\$d)",
                                                alwaysRenderCount,
                                            ),
                                        )
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("avatar_render_filter_always_render"),
                                )
                                ThemedChip(
                                    selected = activeFilter == AvatarRenderFilter.JELLYDOLL,
                                    onClick = { activeFilter = AvatarRenderFilter.JELLYDOLL },
                                    label = {
                                        Text(
                                            viewerStringResource(
                                                "avatar_render_settings_filter_jellydoll",
                                                "JellyDoll (%1\$d)",
                                                jellyDollCount,
                                            ),
                                        )
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("avatar_render_filter_jellydoll"),
                                )
                            }
                        }
                    }

                    if (filteredRows.isEmpty()) {
                        item(key = "avatar_render_empty_state") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = sectionSpacing, vertical = sectionSpacing),
                                contentAlignment = Alignment.Center,
                            ) {
                                LinkpointStateBlock(
                                    title = stringResource(
                                        if (allRows.isEmpty()) {
                                            ViewerResourceBridge.stringResByName("avatar_render_settings_empty_title", "No avatar render exceptions")
                                        } else {
                                            ViewerResourceBridge.stringResByName("avatar_render_settings_empty_filtered_title", "No matching residents")
                                        },
                                    ),
                                    message = stringResource(
                                        if (allRows.isEmpty()) {
                                            ViewerResourceBridge.stringResByName("avatar_render_settings_empty_subtitle", "Add a resident or set Always Render / JellyDoll from 3D World or Nearby Radar.")
                                        } else {
                                            ViewerResourceBridge.stringResByName("avatar_render_settings_empty_filtered_subtitle", "Try a different name, UUID, or filter.")
                                        },
                                    ),
                                    scrollable = false,
                                    modifier = Modifier.testTag("avatar_render_empty_state"),
                                )
                            }
                        }
                    } else {
                        items(
                            items = filteredRows,
                            key = { it.record.avatarId.toString() },
                        ) { row ->
                            val updatedText = formatAvatarOverrideUpdatedLabel(
                                context = context,
                                updatedAtMs = row.record.updatedAtMs,
                            )
                            val metadataLine = when {
                                row.isFriend && updatedText != null ->
                                    viewerStringResource("avatar_render_settings_meta_friend_and_updated", "Friend · %1\$s", updatedText)

                                row.isFriend ->
                                    viewerStringResource("avatar_render_settings_friend_label", "Friend")

                                updatedText != null -> updatedText

                                else -> row.record.avatarId.toString()
                            }
                            Box(modifier = Modifier.padding(horizontal = sectionSpacing)) {
                                AvatarRenderOverrideCard(
                                    avatarId = row.record.avatarId,
                                    displayName = row.displayName,
                                    metadata = metadataLine,
                                    currentOverride = row.record.override,
                                    onSelectOverride = { nextOverride ->
                                        host.setAvatarOverride(
                                            avatarId = row.record.avatarId,
                                            override = nextOverride,
                                            displayName = row.displayName,
                                        )
                                    },
                                )
                            }
                        }
                    }

                    if (foldFooterIntoList) {
                        item(key = "avatar_render_footer") {
                            footerBlock(false)
                        }
                    }
                }
                if (!foldFooterIntoList) {
                    footerBlock(true)
                }
            }
        }
    }

    if (showAddResidentPicker) {
        FeatureSettingsHostBridge.host.ResidentPickerDialog(
            host = host,
            dialogTitleOverride = viewerStringResource("avatar_render_settings_add_resident_dialog_title", "Add avatar render exception"),
            onDismiss = { showAddResidentPicker = false },
            onConfirmShare = { recipientId, recipientName ->
                showAddResidentPicker = false
                if (recipientId != host.session.selfId) {
                    host.setAvatarOverride(
                        avatarId = recipientId,
                        override = AvatarRenderOverride.ALWAYS_RENDER,
                        displayName = recipientName,
                    )
                    if (activeFilter == AvatarRenderFilter.JELLYDOLL) {
                        activeFilter = AvatarRenderFilter.ALL
                    }
                }
            },
        )
    }

    if (showClearAllConfirm) {
        ThemedDialog(
            title = viewerStringResource("avatar_render_settings_clear_all_title", "Clear all avatar render overrides?"),
            onDismissRequest = { showClearAllConfirm = false },
            modifier = Modifier.testTag("avatar_render_clear_all_dialog"),
            confirmButton = {
                ThemedButton(
                    onClick = {
                        showClearAllConfirm = false
                        host.clearAvatarOverrides()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("avatar_render_clear_all_confirm"),
                ) {
                    Text(viewerStringResource("avatar_render_settings_clear_all_confirm", "Clear All"))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { showClearAllConfirm = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(viewerStringResource("action_cancel", "Cancel"))
                }
            },
        ) {
            Text(
                viewerPluralStringResource(
                    "avatar_render_settings_clear_all_message",
                    "Remove %1\$d saved per-resident render override for this grid?",
                    "Remove all %1\$d saved per-resident render overrides for this grid?",
                    allRows.size,
                    allRows.size,
                ),
            )
        }
    }
}

@Composable
private fun AvatarRenderOverrideCard(
    avatarId: UUID,
    displayName: String,
    metadata: String,
    currentOverride: AvatarRenderOverride,
    onSelectOverride: (AvatarRenderOverride) -> Unit,
) {
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("avatar_render_row_$avatarId"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            // guardrail-allow-literal-spacing: tight micro-gap between title and metadata
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = metadata,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            ThemedSegmentedSelector(
                options = listOf(
                    ThemedSegmentedOption(
                        value = AvatarRenderOverride.AUTO,
                        label = viewerStringResource("world_action_render_override_auto", "Auto"),
                        testTag = "avatar_render_row_${avatarId}_auto",
                    ),
                    ThemedSegmentedOption(
                        value = AvatarRenderOverride.ALWAYS_RENDER,
                        label = viewerStringResource("world_action_render_override_always_render", "Always Render"),
                        testTag = "avatar_render_row_${avatarId}_always_render",
                    ),
                    ThemedSegmentedOption(
                        value = AvatarRenderOverride.ALWAYS_JELLYDOLL,
                        label = viewerStringResource("world_action_render_override_jellydoll", "JellyDoll"),
                        testTag = "avatar_render_row_${avatarId}_jellydoll",
                    ),
                ),
                selectedValue = currentOverride,
                onSelect = onSelectOverride,
                role = Role.RadioButton,
                fillMaxWidth = true,
                compact = true,
                sound = UiInteractionSound.SELECTION_TICK,
            )
        }
    }
}

private fun formatAvatarOverrideUpdatedLabel(
    context: android.content.Context,
    updatedAtMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String? {
    if (updatedAtMs <= 0L) return null
    return runCatching {
        val updatedDate = Instant.ofEpochMilli(updatedAtMs).atZone(zoneId).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val days = ChronoUnit.DAYS.between(updatedDate, today)
        when {
            days <= 0L -> context.getString(ViewerResourceBridge.stringResByName("avatar_render_settings_updated_today", "Updated today"))

            days == 1L -> context.getString(ViewerResourceBridge.stringResByName("avatar_render_settings_updated_yesterday", "Updated yesterday"))

            days in 2L..6L -> context.resources.getQuantityString(
                ViewerResourceBridge.pluralResByName("avatar_render_settings_updated_days_ago", "Updated %1\$d day ago", "Updated %1\$d days ago"),
                days.toInt(),
                days.toInt(),
            )

            days in 7L..13L -> context.getString(ViewerResourceBridge.stringResByName("avatar_render_settings_updated_last_week", "Updated last week"))

            else -> context.getString(
                ViewerResourceBridge.stringResByName("avatar_render_settings_updated_on", "Updated %1\$s"),
                LocaleFormatters.formatLocalizedDateTime(
                    timestampMs = updatedAtMs,
                    zoneId = zoneId,
                    locale = locale,
                ),
            )
        }
    }.getOrNull()
}
