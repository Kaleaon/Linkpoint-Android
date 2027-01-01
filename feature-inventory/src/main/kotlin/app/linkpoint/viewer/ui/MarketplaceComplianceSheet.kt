package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.inventory.MarketplaceValidationCode
import app.linkpoint.core.inventory.MarketplaceValidationFinding
import app.linkpoint.core.inventory.MarketplaceValidationReport
import app.linkpoint.core.inventory.MarketplaceValidationSeverity
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarketplaceComplianceReportSheet(
    row: MarketplaceListingRow,
    report: MarketplaceValidationReport?,
    isChecking: Boolean,
    busy: Boolean,
    onCreateListing: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetTitle = stringResource(FeatureInventoryR.string.inventory_marketplace_check_sheet_title, row.folderName)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = sheetTitle,
        sheetState = sheetState,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        compactBodyHeaderReserve = 200.dp * currentEffectiveFontScale().coerceAtLeast(1f),
        delegateHeaderFocus = true,
        modifier = Modifier.testTag("marketplace_compliance_sheet"),
    ) {
        val density = LocalLinkpointDensity.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding, vertical = density.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = sheetTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("marketplace_compliance_title"),
                )
                ThemedIconButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("marketplace_compliance_close_icon"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("action_close", "Close")),
                    )
                }
            }

            if (isChecking || report == null) {
                SkeletonCardList(
                    contentDescription = stringResource(FeatureInventoryR.string.inventory_marketplace_check_loading),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("marketplace_compliance_loading"),
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .testTag("marketplace_compliance_findings"),
                ) {
                    report.findings.forEachIndexed { index, finding ->
                        if (index > 0) {
                            ThemedHorizontalDivider(modifier = Modifier.fillMaxWidth())
                        }
                        MarketplaceValidationFindingRow(finding = finding)
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (
                    !isChecking &&
                    report != null &&
                    row.status == MarketplaceListingStatus.UNASSOCIATED &&
                    row.folderId != null &&
                    report.canCreateListing
                ) {
                    ThemedButton(
                        onClick = onCreateListing,
                        enabled = !busy,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("marketplace_compliance_create_button"),
                    ) {
                        Text(stringResource(FeatureInventoryR.string.inventory_marketplace_action_create_listing))
                    }
                }
                ThemedButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("marketplace_compliance_close_button"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("action_close", "Close")))
                }
            }
        }
    }
}

@Composable
private fun MarketplaceValidationFindingRow(
    finding: MarketplaceValidationFinding,
) {
    val density = LocalLinkpointDensity.current
    val (icon, tint) = when (finding.severity) {
        MarketplaceValidationSeverity.PASS -> LinkpointIcons.Status.CheckCircle to MaterialTheme.colorScheme.primary
        MarketplaceValidationSeverity.WARNING -> LinkpointIcons.Status.Warning to MaterialTheme.colorScheme.tertiary
        MarketplaceValidationSeverity.ERROR -> LinkpointIcons.Status.ErrorOutline to MaterialTheme.colorScheme.error
    }
    val (title, detail) = localizedValidationFindingCopy(finding)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = density.sectionSpacing)
            .testTag("marketplace_finding_${finding.code.name.lowercase()}"),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .size(22.dp)
                .padding(top = 2.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun localizedValidationFindingCopy(
    finding: MarketplaceValidationFinding,
): Pair<String, String> {
    val samples = finding.sampleNames.joinToString(", ")
    return when (finding.code) {
        MarketplaceValidationCode.VERSION_FOLDER_READY -> {
            val foldersLabel = pluralStringResource(
                FeatureInventoryR.plurals.inventory_marketplace_check_version_ready_folders,
                finding.count,
                finding.count,
            )
            val itemsLabel = pluralStringResource(
                FeatureInventoryR.plurals.inventory_marketplace_check_version_ready_items,
                finding.secondaryCount,
                finding.secondaryCount,
            )
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_version_ready_title) to
                stringResource(
                    FeatureInventoryR.string.inventory_marketplace_check_version_ready_detail,
                    foldersLabel,
                    itemsLabel,
                )
        }

        MarketplaceValidationCode.MISSING_VERSION_FOLDER ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_missing_version_title) to
                stringResource(FeatureInventoryR.string.inventory_marketplace_check_missing_version_detail)

        MarketplaceValidationCode.MULTIPLE_VERSION_FOLDERS ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_multiple_versions_title) to
                pluralStringResource(
                    FeatureInventoryR.plurals.inventory_marketplace_check_multiple_versions_detail,
                    finding.count,
                    finding.count,
                )

        MarketplaceValidationCode.EMPTY_VERSION_FOLDER ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_empty_version_title) to
                stringResource(FeatureInventoryR.string.inventory_marketplace_check_empty_version_detail)

        MarketplaceValidationCode.TRANSFER_PERMISSIONS_VALID ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_transfer_valid_title) to
                stringResource(FeatureInventoryR.string.inventory_marketplace_check_transfer_valid_detail)

        MarketplaceValidationCode.NON_TRANSFERABLE_ITEMS ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_non_transfer_title) to
                pluralStringResource(
                    FeatureInventoryR.plurals.inventory_marketplace_check_non_transfer_detail,
                    finding.count,
                    finding.count,
                    samples,
                )

        MarketplaceValidationCode.FORBIDDEN_INVENTORY_LINKS ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_forbidden_links_title) to
                pluralStringResource(
                    FeatureInventoryR.plurals.inventory_marketplace_check_forbidden_links_detail,
                    finding.count,
                    finding.count,
                    samples,
                )

        MarketplaceValidationCode.INVALID_STOCK_FOLDER_PLACEMENT ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_invalid_stock_title) to
                stringResource(FeatureInventoryR.string.inventory_marketplace_check_invalid_stock_detail)

        MarketplaceValidationCode.MISPLACED_NO_COPY_ITEMS ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_misplaced_nocopy_title) to
                pluralStringResource(
                    FeatureInventoryR.plurals.inventory_marketplace_check_misplaced_nocopy_detail,
                    finding.count,
                    finding.count,
                    samples,
                )

        MarketplaceValidationCode.NO_COPY_STOCK_READY ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_stock_ready_title) to
                pluralStringResource(
                    FeatureInventoryR.plurals.inventory_marketplace_check_stock_ready_detail,
                    finding.count,
                    finding.count,
                )

        MarketplaceValidationCode.EMPTY_STOCK_FOLDER ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_empty_stock_title) to
                stringResource(FeatureInventoryR.string.inventory_marketplace_check_empty_stock_detail)

        MarketplaceValidationCode.MAX_DEPTH_EXCEEDED ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_max_depth_title) to
                stringResource(FeatureInventoryR.string.inventory_marketplace_check_max_depth_detail, finding.count)

        MarketplaceValidationCode.FOLDER_FETCH_FAILED ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_fetch_failed_title) to
                pluralStringResource(
                    FeatureInventoryR.plurals.inventory_marketplace_check_fetch_failed_detail,
                    finding.count,
                    finding.count,
                )

        MarketplaceValidationCode.LISTING_FOLDER_MISSING ->
            stringResource(FeatureInventoryR.string.inventory_marketplace_check_folder_missing_title) to
                stringResource(FeatureInventoryR.string.inventory_marketplace_check_folder_missing_detail)
    }
}
