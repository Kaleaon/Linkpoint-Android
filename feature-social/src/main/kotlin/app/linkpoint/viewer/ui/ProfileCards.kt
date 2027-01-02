package app.linkpoint.viewer.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AvatarPickDetail
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedExpandableRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun ProfileSecondLifeCard(
    profile: AvatarProfile,
    residentKey: String,
    translationController: ChatTranslationController,
    onOpenExternalUri: (Uri) -> Boolean,
) {
    val noBioLabel = stringResource(FeatureSocialR.string.social_profile_no_biography)
    val rawUrl = profile.profileUrl.trim()
    val safeWebUri = remember(rawUrl) { parseSafeHttpUri(rawUrl) }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_card_2nd_life"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing / 2),
        ) {
            ThemedSectionTitle(stringResource(FeatureSocialR.string.social_profile_card_second_life))
            if (profile.about.isNotBlank()) {
                TranslatableTextBlock(
                    contentKey = "profile_about:$residentKey",
                    rawText = profile.about,
                    controller = translationController,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    textColor = contentCs.onSurface,
                    textModifier = Modifier.testTag("profile_bio_text"),
                )
            } else {
                Text(
                    text = noBioLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("profile_bio_text"),
                )
            }
            if (rawUrl.isNotEmpty()) {
                if (safeWebUri != null) {
                    ThemedButton(
                        onClick = { val _ = onOpenExternalUri(safeWebUri) },
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_web_link"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.OpenExternal,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(rawUrl, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_profile_extras_web, rawUrl),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("profile_web_unsafe_text"),
                    )
                }
            }
        }
    }
}

@Composable
fun ProfileGroupsCard(
    groups: List<ProfileGroupDisplayItem>,
) {
    val sharedBadgeLabel = stringResource(FeatureSocialR.string.social_profile_group_shared_badge)

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_card_groups"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val look = LocalLinkpointLook.current
        val density = look.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(FeatureSocialR.string.social_profile_card_groups))
            if (groups.isEmpty()) {
                Text(
                    text = stringResource(FeatureSocialR.string.social_profile_groups_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    groups.forEachIndexed { index, group ->
                        if (look.chipsEnabled) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                containerColor = if (group.isShared) contentCs.secondaryContainer else contentCs.surfaceContainerHigh,
                                modifier = Modifier.testTag("profile_group_badge_$index"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                                    horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = group.groupName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (group.isShared) contentCs.onSecondaryContainer else contentCs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (group.isShared) {
                                        ThemedStatusBadge(
                                            label = sharedBadgeLabel,
                                            tone = StatusBadgeTone.POSITIVE,
                                            stateDescriptionText = sharedBadgeLabel,
                                            modifier = Modifier.testTag("profile_group_shared_badge_$index"),
                                        )
                                    }
                                }
                            }
                        } else {
                            if (index > 0) {
                                Text(
                                    text = "·",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = contentCs.outlineVariant,
                                    modifier = Modifier
                                        .padding(vertical = 2.dp)
                                        .clearAndSetSemantics {
                                            testTag = "profile_group_separator_${index - 1}"
                                        },
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(vertical = 2.dp),
                            ) {
                                Text(
                                    text = group.groupName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("profile_group_label_$index"),
                                )
                                if (group.isShared) {
                                    ThemedStatusBadge(
                                        label = sharedBadgeLabel,
                                        tone = StatusBadgeTone.POSITIVE,
                                        stateDescriptionText = sharedBadgeLabel,
                                        modifier = Modifier.testTag("profile_group_shared_badge_$index"),
                                    )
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
fun ProfileRezzedCard(
    profile: AvatarProfile,
    partnerId: UUID?,
    partnerName: String?,
    onOpenPartnerProfile: (UUID, String) -> Unit,
    parsedRezDay: app.linkpoint.viewer.calendar.RezDayDate? = null,
    isRezDayReminderScheduled: Boolean = false,
    onToggleRezDayReminder: (() -> Unit)? = null,
) {
    val published = (profile.flags and ProfileFlagBits.ALLOW_PUBLISH) != 0L

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_card_rezzed"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
        ) {
            ThemedSectionTitle(
                title = stringResource(FeatureSocialR.string.social_profile_card_rezzed),
            )
            Text(
                text = stringResource(
                    FeatureSocialR.string.social_profile_born_on,
                    profile.bornOn.takeIf { it.isNotBlank() } ?: "—",
                ),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.primary,
            )
            if (parsedRezDay != null && onToggleRezDayReminder != null) {
                RezDayReminderControls(
                    rezDay = parsedRezDay,
                    isReminderScheduled = isRezDayReminderScheduled,
                    onToggleReminder = onToggleRezDayReminder,
                    countdownTestTag = "profile_rez_day_countdown",
                    toggleTestTag = "profile_rez_day_remind_toggle",
                )
            }
            if (partnerId != null) {
                val resolvedPartner = partnerName?.takeIf { it.isNotBlank() } ?: partnerId.toString()
                ThemedButton(
                    onClick = { onOpenPartnerProfile(partnerId, resolvedPartner) },
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 0.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_partner_btn"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_profile_extras_partner, resolvedPartner),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = stringResource(
                    if (published) {
                        FeatureSocialR.string.social_profile_listed_in_search
                    } else {
                        FeatureSocialR.string.social_profile_hidden_from_search
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("profile_search_status"),
            )
        }
    }
}

@Composable
fun ProfilePickRowCard(
    host: ViewerHost,
    pick: AvatarPickSummary,
    isSelected: Boolean,
    pickDetailState: AsyncLoadState<AvatarPickDetail>,
    onToggleSelect: () -> Unit,
    onRetryDetail: () -> Unit,
    onTeleportToPick: (String, Float, Float, Float) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val untitledLabel = stringResource(FeatureSocialR.string.social_profile_untitled_pick)
    val displayTitle = pick.name.ifBlank { untitledLabel }

    ThemedCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedExpandableRow(
                expanded = isSelected,
                onClick = onToggleSelect,
                role = Role.Button,
                contentDescription = displayTitle,
                contentPadding = PaddingValues(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .semantics {
                        selected = isSelected
                    }
                    .testTag("profile_pick_item_${pick.pickId}"),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!isSelected) {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_profile_pick_tap_to_inspect),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    imageVector = if (isSelected) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }

            if (isSelected) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    when (pickDetailState) {
                        is AsyncLoadState.Loading -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_pick_detail_loading"),
                            ) {
                                SkeletonDetail(
                                    contentDescription = pickDetailState.label
                                        ?: stringResource(FeatureSocialR.string.social_profile_pick_loading_details),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        is AsyncLoadState.Error -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_pick_detail_error"),
                                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                ThemedInlineStatusBanner(
                                    message = pickDetailState.message
                                        ?: stringResource(FeatureSocialR.string.social_profile_pick_detail_failed, displayTitle),
                                    modifier = Modifier.fillMaxWidth(),
                                    tone = StatusBadgeTone.ERROR,
                                    textStyle = MaterialTheme.typography.bodySmall,
                                    liveRegionMode = LiveRegionMode.Assertive,
                                )
                                ThemedButton(
                                    onClick = onRetryDetail,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("profile_pick_detail_retry"),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Text(stringResource(UiComponentsR.string.action_retry))
                                }
                            }
                        }

                        is AsyncLoadState.Loaded -> {
                            val detail = pickDetailState.data
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_pick_detail_content"),
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                verticalAlignment = Alignment.Top,
                            ) {
                                if (detail.snapshotId != Messages.NULL_UUID) {
                                    ProfileTexturePreview(
                                        host = host,
                                        textureId = detail.snapshotId,
                                        contentDescription = stringResource(
                                            FeatureSocialR.string.social_profile_extras_item_snapshot_cd,
                                            detail.name.ifBlank { stringResource(FeatureSocialR.string.social_profile_extras_pick_default) },
                                        ),
                                        previewSize = 64.dp,
                                        modifier = Modifier
                                            .size(64.dp)
                                            .testTag("profile_pick_snapshot"),
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                                ) {
                                    Text(
                                        text = detail.description.ifBlank {
                                            stringResource(FeatureSocialR.string.social_profile_no_description)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = contentCs.onSurface,
                                    )
                                    if (detail.simName.isNotBlank()) {
                                        Text(
                                            text = formatGlobalLocation(
                                                detail.simName,
                                                detail.posGlobalX,
                                                detail.posGlobalY,
                                                detail.posGlobalZ,
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentCs.onSurfaceVariant,
                                            modifier = Modifier.testTag("profile_pick_location"),
                                        )
                                    }
                                }
                            }

                            if (detail.simName.isNotBlank()) {
                                val (lx, ly, lz) = globalToLocalCoords(
                                    detail.posGlobalX,
                                    detail.posGlobalY,
                                    detail.posGlobalZ,
                                )
                                ThemedButton(
                                    onClick = { onTeleportToPick(detail.simName, lx, ly, lz) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("profile_pick_teleport_btn"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.World.TravelExplore,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                    Text(stringResource(FeatureSocialR.string.social_profile_extras_teleport_to_pick))
                                }
                            }
                        }

                        else -> Unit
                    }
                }
            }
        }
    }
}
