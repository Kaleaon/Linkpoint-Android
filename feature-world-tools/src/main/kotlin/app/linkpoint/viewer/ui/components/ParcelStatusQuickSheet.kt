package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.LocalRecompositionObserver
import app.linkpoint.viewer.ui.ParcelRestrictionFlag
import app.linkpoint.viewer.ui.ParcelStatusSnapshot
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Material 3 modal bottom sheet opened from [TopBarLocationCluster] displaying the current parcel
 * name, region and integer coordinates, maturity rating pill, all active parcel restrictions, and
 * quick actions for About Land, Copy SLurl, and Add Landmark.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParcelStatusQuickSheet(
    snapshot: ParcelStatusSnapshot,
    onDismiss: () -> Unit,
    onAboutLand: () -> Unit,
    onCopySlurl: (String) -> Unit,
    onAddLandmark: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LocalRecompositionObserver.current?.invoke("ParcelStatusQuickSheet")
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val hiddenLabel = stringResource(UiComponentsR.string.shell_root_location_hidden)
    val sheetTitle = when {
        snapshot.hideLocation -> hiddenLabel
        !snapshot.parcelName.isNullOrBlank() -> snapshot.parcelName.orEmpty()
        !snapshot.regionName.isNullOrBlank() -> snapshot.regionName.orEmpty()
        else -> "—"
    }
    val sheetSubtitle = when {
        snapshot.hideLocation -> null

        !snapshot.regionName.isNullOrBlank() && snapshot.coordinates != null -> {
            val (x, y, z) = snapshot.coordinates ?: Triple(0, 0, 0)
            "${snapshot.regionName} ($x, $y, $z)"
        }

        !snapshot.regionName.isNullOrBlank() && !snapshot.parcelName.isNullOrBlank() -> snapshot.regionName

        else -> null
    }
    val maturityLabel = if (snapshot.hideLocation) null else localizedMaturityLabel(snapshot.maturityKind)
    val slurl = snapshot.buildSlurl()
    val canCopySlurl = !snapshot.hideLocation && slurl != null
    val canAddLandmark = !snapshot.hideLocation && snapshot.isConnected

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = sheetTitle,
        subtitle = sheetSubtitle,
        subtitleTestTag = "parcel_status_sheet_subtitle",
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        sheetState = sheetState,
        modifier = modifier.testTag("parcel_status_quick_sheet"),
        headerActions = if (maturityLabel != null) {
            {
                val (pillBg, pillFg) = maturityBadgeColors(snapshot.maturityKind)
                val pillCd = stringResource(FeatureWorldToolsR.string.shell_topbar_maturity_badge_cd, maturityLabel)
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = pillBg,
                    contentColor = pillFg,
                    modifier = Modifier
                        .semantics { contentDescription = pillCd }
                        .testTag("parcel_status_sheet_maturity_pill"),
                ) {
                    Text(
                        text = maturityLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = densityTokens.controlHorizontalPadding,
                            vertical = densityTokens.microSpacing,
                        ),
                    )
                }
            }
        } else {
            null
        },
    ) {
        val sheetCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
        ) {
            if (snapshot.hideLocation) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.shell_topbar_parcel_location_hidden_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = sheetCs.onSurfaceVariant,
                    modifier = Modifier.testTag("parcel_status_location_hidden_note"),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.shell_topbar_parcel_restrictions_heading),
                    style = MaterialTheme.typography.titleMedium,
                    color = sheetCs.onSurface,
                )
                if (snapshot.activeRestrictions.isEmpty()) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.shell_topbar_parcel_no_restrictions),
                        style = MaterialTheme.typography.bodyMedium,
                        color = sheetCs.onSurfaceVariant,
                        modifier = Modifier.testTag("parcel_status_no_restrictions"),
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        snapshot.activeRestrictions.forEach { flag ->
                            ParcelRestrictionChip(flag = flag)
                        }
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = onAboutLand,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("parcel_status_action_about_land"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Info,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(densityTokens.compactSpacing))
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.shell_topbar_parcel_action_about_land),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                ThemedButton(
                    onClick = { slurl?.let(onCopySlurl) },
                    enabled = canCopySlurl,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("parcel_status_action_copy_slurl"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Copy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(densityTokens.compactSpacing))
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.shell_topbar_parcel_action_copy_slurl),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                ThemedButton(
                    onClick = onAddLandmark,
                    enabled = canAddLandmark,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("parcel_status_action_add_landmark"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.BookmarkAdd,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(densityTokens.compactSpacing))
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.shell_topbar_parcel_action_add_landmark),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ParcelRestrictionChip(
    flag: ParcelRestrictionFlag,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    val label = stringResource(flag.labelRes())
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainer,
        contentColor = cs.onSurface,
        modifier = modifier
            .defaultMinSize(minHeight = 40.dp)
            .testTag("parcel_status_restriction_${flag.name.lowercase()}"),
    ) {
        val tileCs = MaterialTheme.colorScheme
        val iconTint = if (flag == ParcelRestrictionFlag.DAMAGE) tileCs.error else tileCs.onSurfaceVariant
        Row(
            modifier = Modifier.padding(
                horizontal = densityTokens.controlHorizontalPadding,
                vertical = densityTokens.compactSpacing,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
        ) {
            Icon(
                imageVector = flag.icon(),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = tileCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
