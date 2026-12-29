package app.linkpoint.viewer.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.ShapeXmlCodec
import app.linkpoint.core.scene.ShapeXmlImportError
import app.linkpoint.core.scene.ShapeXmlImportResult
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafDocumentReadResult
import app.linkpoint.viewer.data.SafDocumentReader
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs

/** State holder for SAF XML shape export/import and diff preview modal presentation. */
internal class ShapeXmlTransferState(
    val xmlError: String?,
    val pendingPreview: ShapeImportDiffPreview?,
    val onExportXml: () -> Unit,
    val onImportXml: () -> Unit,
    val onDismissPreview: () -> Unit,
    val onApplyPreview: (Set<String>) -> Unit,
    val onDismissError: () -> Unit,
)

@Composable
internal fun rememberShapeXmlTransferState(
    host: ViewerHost,
    wornShapeItemId: UUID?,
    baseShapeName: String,
    isSyncInProgress: Boolean,
    onApplyParamsToScene: (ByteArray) -> Unit,
    onStatusMessage: (String?) -> Unit,
    onClearSyncError: () -> Unit,
    exportXmlOverride: ((String) -> Unit)? = null,
    importXmlOverride: (((fileName: String, bytes: ByteArray) -> Unit) -> Unit)? = null,
): ShapeXmlTransferState {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var xmlError by remember { mutableStateOf<String?>(null) }
    var pendingImportPreview by remember { mutableStateOf<ShapeImportDiffPreview?>(null) }

    fun handleImportedXmlBytes(
        fileName: String,
        bytes: ByteArray,
    ) {
        val currentState = host.appearanceDraft.state.value
        if (!currentState.hydrated) return
        when (val parsed = ShapeXmlCodec.importXml(bytes)) {
            is ShapeXmlImportResult.Success -> {
                xmlError = null
                val activeShapeWearable = currentState.activeWearableFor(WearableType.SHAPE, wornShapeItemId)
                    ?: currentState.activeWearableFor(WearableType.SHAPE)
                val sessionCanModify = host.session.canModifyWearable(WearableType.SHAPE, wornShapeItemId)
                val modifiable = BodyShapeEditorLogic.isWornShapeModifiable(
                    activeWearable = activeShapeWearable,
                    sessionCanModify = sessionCanModify,
                )
                pendingImportPreview = BodyShapeEditorLogic.buildImportDiffPreview(
                    fileName = fileName,
                    archetypeName = parsed.archetypeName,
                    currentParams = currentState.params,
                    importedParams = parsed.parameters,
                    skippedNonShapeCount = parsed.skippedNonShapeCount,
                    wornShapeModifiable = modifiable,
                )
            }

            is ShapeXmlImportResult.Failure -> {
                xmlError = formatShapeXmlImportError(ctx, parsed.error)
                onStatusMessage(null)
            }
        }
    }

    val exportXmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/xml"),
    ) { uri: Uri? ->
        if (uri != null) {
            val currentState = host.appearanceDraft.state.value
            if (!currentState.hydrated) return@rememberLauncherForActivityResult
            val xmlPayload = ShapeXmlCodec.exportXml(
                visualParams = currentState.params,
                archetypeName = baseShapeName,
            )
            val _ = scope.launch {
                val writeOutcome = withContext(Dispatchers.IO) {
                    SafDocumentWriter.writeText(ctx, uri, xmlPayload)
                }
                writeOutcome.fold(
                    onSuccess = {
                        xmlError = null
                        onStatusMessage(ctx.getString(R.string.settings_outfits_appearance_xml_export_success))
                    },
                    onFailure = { err ->
                        xmlError = ctx.getString(
                            R.string.settings_outfits_appearance_xml_export_failed,
                            err.toUserFacingError(
                                context = ctx,
                                fallbackResId = R.string.core_error_generic,
                                logTag = "ShapeXml",
                            ),
                        )
                    },
                )
            }
        }
    }

    val importXmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            val _ = scope.launch {
                val readResult = withContext(Dispatchers.IO) {
                    SafDocumentReader.readDocument(
                        context = ctx,
                        uri = uri,
                        maxBytes = ShapeXmlCodec.MAX_IMPORT_BYTES.toLong(),
                        fallbackDisplayName = "shape.xml",
                    )
                }
                when (readResult) {
                    is SafDocumentReadResult.Success -> handleImportedXmlBytes(readResult.displayName, readResult.bytes)

                    is SafDocumentReadResult.TooLarge -> {
                        xmlError = ctx.getString(R.string.settings_outfits_appearance_xml_import_too_large)
                        onStatusMessage(null)
                    }

                    is SafDocumentReadResult.Unreadable -> {
                        xmlError = ctx.getString(
                            R.string.settings_outfits_appearance_xml_import_read_error,
                            readResult.message,
                        )
                        onStatusMessage(null)
                    }
                }
            }
        }
    }

    return ShapeXmlTransferState(
        xmlError = xmlError,
        pendingPreview = pendingImportPreview,
        onExportXml = {
            val currentState = host.appearanceDraft.state.value
            if (currentState.hydrated && !isSyncInProgress) {
                xmlError = null
                if (exportXmlOverride != null) {
                    val xmlPayload = ShapeXmlCodec.exportXml(
                        visualParams = currentState.params,
                        archetypeName = baseShapeName,
                    )
                    exportXmlOverride(xmlPayload)
                    onStatusMessage(ctx.getString(R.string.settings_outfits_appearance_xml_export_success))
                } else {
                    val _ = exportXmlLauncher.safeLaunch(BodyShapeEditorLogic.defaultExportFileName(baseShapeName)) {
                        xmlError = ctx.getString(R.string.picker_file_unavailable)
                    }
                }
            }
        },
        onImportXml = {
            val currentState = host.appearanceDraft.state.value
            if (currentState.hydrated && !isSyncInProgress) {
                xmlError = null
                if (importXmlOverride != null) {
                    importXmlOverride(::handleImportedXmlBytes)
                } else {
                    val _ = importXmlLauncher.safeLaunch(arrayOf("application/xml", "text/xml", "*/*")) {
                        xmlError = ctx.getString(R.string.picker_file_unavailable)
                    }
                }
            }
        },
        onDismissPreview = { pendingImportPreview = null },
        onApplyPreview = { selectedCategories ->
            val preview = pendingImportPreview
            pendingImportPreview = null
            if (preview != null) {
                val filtered = BodyShapeEditorLogic.filterImportedParamsByCategories(preview, selectedCategories)
                if (filtered.isNotEmpty()) {
                    val nextState = host.appearanceDraft.onImportShapeParams(
                        importedParams = filtered,
                        itemId = wornShapeItemId,
                    )
                    onApplyParamsToScene(nextState.previewParams)
                    onClearSyncError()
                    xmlError = null
                    onStatusMessage(
                        ctx.resources.getQuantityString(
                            R.plurals.settings_outfits_appearance_xml_import_applied,
                            filtered.size,
                            filtered.size,
                        ),
                    )
                }
            }
        },
        onDismissError = { xmlError = null },
    )
}

private fun formatShapeXmlImportError(
    ctx: Context,
    error: ShapeXmlImportError,
): String = when (error) {
    ShapeXmlImportError.EMPTY_INPUT -> ctx.getString(R.string.settings_outfits_appearance_xml_import_empty_input)
    ShapeXmlImportError.TOO_LARGE -> ctx.getString(R.string.settings_outfits_appearance_xml_import_too_large)
    ShapeXmlImportError.MALFORMED_XML -> ctx.getString(R.string.settings_outfits_appearance_xml_import_malformed)
    ShapeXmlImportError.UNSUPPORTED_VERSION -> ctx.getString(R.string.settings_outfits_appearance_xml_import_unsupported_version)
    ShapeXmlImportError.INVALID_SCHEMA -> ctx.getString(R.string.settings_outfits_appearance_xml_import_invalid_schema)
    ShapeXmlImportError.EMPTY_PARAMS -> ctx.getString(R.string.settings_outfits_appearance_xml_import_empty_params)
}

/**
 * Modal bottom sheet presenting a before-and-after diff preview for a Firestorm XML shape import,
 * with per-category selection toggles, no-modify and sex-change warnings, and Cancel / Apply actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShapeXmlImportPreviewSheet(
    preview: ShapeImportDiffPreview,
    onDismiss: () -> Unit,
    onApply: (selectedCategories: Set<String>) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var selectedCategories by remember(preview) {
        mutableStateOf(preview.changedByCategory.keys.toSet())
    }
    var expandedCategories by remember(preview) {
        mutableStateOf(preview.changedByCategory.keys.toSet())
    }
    val effectiveSexChanges = remember(preview, selectedCategories) {
        BodyShapeEditorLogic.effectiveSexChanges(preview, selectedCategories)
    }
    val effectiveChangedByCategory = remember(preview, selectedCategories) {
        BodyShapeEditorLogic.effectiveChangedByCategory(preview, selectedCategories)
    }
    val categories = remember(effectiveChangedByCategory) {
        effectiveChangedByCategory.keys.toList()
    }
    val selectedChangedCount = remember(effectiveChangedByCategory, selectedCategories) {
        effectiveChangedByCategory.entries.sumOf { (category, diffs) ->
            if (category in selectedCategories) diffs.size else 0
        }
    }

    val density = LocalLinkpointLook.current.densityTokens
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_outfits_appearance_xml_import_preview_title),
        closeTestTag = "shape_import_preview_close",
        closeContentDescription = stringResource(R.string.settings_outfits_appearance_xml_import_close_cd),
        scrollableBody = false,
        modifier = Modifier.testTag("shape_import_preview_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        footer = {
            val footerPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 0.dp)
            val footerSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            AdaptiveCardActionBar(
                modifier = Modifier.testTag("shape_import_preview_footer"),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = footerSpacing,
                verticalSpacing = footerSpacing,
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.settings_outfits_appearance_xml_import_cancel),
                        onClick = onDismiss,
                        variant = ThemedButtonVariant.OUTLINED,
                        contentPadding = footerPadding,
                        testTag = "shape_import_preview_cancel",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(
                            R.string.settings_outfits_appearance_xml_import_apply_button,
                            selectedChangedCount,
                        ),
                        onClick = { onApply(selectedCategories) },
                        enabled = selectedChangedCount > 0,
                        contentPadding = footerPadding,
                        testTag = "shape_import_preview_apply",
                    ),
                ),
            )
        },
    ) {
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        val previewRows = remember(preview, categories, effectiveSexChanges) {
            buildList<ShapeImportPreviewRow> {
                add(ShapeImportPreviewRow.FileSummary)
                if (!preview.wornShapeModifiable) {
                    add(ShapeImportPreviewRow.NoModifyBanner)
                }
                if (effectiveSexChanges) {
                    add(ShapeImportPreviewRow.SexChangeBanner)
                }
                if (categories.isEmpty()) {
                    add(ShapeImportPreviewRow.NoChanges)
                } else {
                    categories.forEach { add(ShapeImportPreviewRow.Category(it)) }
                }
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            CompactChromeAdaptiveList(
                items = previewRows,
                key = { row ->
                    when (row) {
                        ShapeImportPreviewRow.FileSummary -> "file_summary"
                        ShapeImportPreviewRow.NoModifyBanner -> "no_modify_banner"
                        ShapeImportPreviewRow.SexChangeBanner -> "sex_change_banner"
                        ShapeImportPreviewRow.NoChanges -> "no_changes"
                        is ShapeImportPreviewRow.Category -> "cat_${row.category}"
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = false))
                    .testTag("shape_import_preview_list"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) { row ->
                when (row) {
                    ShapeImportPreviewRow.FileSummary -> {
                        ThemedSurface(
                            shape = MaterialTheme.shapes.medium,
                            containerColor = cs.surfaceContainer,
                            borderColor = cs.outlineVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shape_import_preview_file_card"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(LocalLinkpointDensity.current.cardPadding),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                ThemedSurface(
                                    role = ThemedSurfaceRole.TILE,
                                    shape = MaterialTheme.shapes.small,
                                    containerColor = cs.surfaceContainerHigh,
                                    borderColor = cs.outlineVariant,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = LinkpointIcons.Inventory.Notecard,
                                            contentDescription = null,
                                            tint = cs.primary,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    Text(
                                        text = preview.fileName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val changedCountText = pluralStringResource(
                                        R.plurals.settings_outfits_appearance_xml_import_changed_count,
                                        preview.totalChangedCount,
                                        preview.totalChangedCount,
                                    )
                                    val unchangedCountText = pluralStringResource(
                                        R.plurals.settings_outfits_appearance_xml_import_unchanged_count,
                                        preview.unchangedCount,
                                        preview.unchangedCount,
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.settings_outfits_appearance_xml_import_counts,
                                            changedCountText,
                                            unchangedCountText,
                                        ),
                                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    ShapeImportPreviewRow.NoModifyBanner -> {
                        val noticeText = stringResource(R.string.settings_outfits_appearance_xml_import_no_modify_notice)
                        ThemedSurface(
                            shape = MaterialTheme.shapes.medium,
                            containerColor = cs.tertiary.copy(alpha = 0.12f),
                            borderColor = cs.tertiary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shape_import_preview_no_modify_banner")
                                .linkpointPoliteStatus(noticeText, mergeDescendants = true),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(LocalLinkpointDensity.current.cardPadding),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Info,
                                    contentDescription = null,
                                    tint = cs.tertiary,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .padding(top = 1.dp),
                                )
                                Text(
                                    text = noticeText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    ShapeImportPreviewRow.SexChangeBanner -> {
                        val warningText = if (preview.afterIsMale) {
                            stringResource(R.string.settings_outfits_appearance_xml_import_sex_change_to_male)
                        } else {
                            stringResource(R.string.settings_outfits_appearance_xml_import_sex_change_to_female)
                        }
                        ThemedSurface(
                            shape = MaterialTheme.shapes.medium,
                            containerColor = cs.themedSubtleContainerTint(ContainerTone.ERROR),
                            borderColor = cs.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shape_import_preview_sex_change_banner")
                                .linkpointPoliteStatus(warningText, mergeDescendants = true),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(LocalLinkpointDensity.current.cardPadding),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Warning,
                                    contentDescription = null,
                                    tint = cs.error,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .padding(top = 1.dp),
                                )
                                Text(
                                    text = warningText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onErrorContainer,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    ShapeImportPreviewRow.NoChanges -> {
                        Text(
                            text = stringResource(R.string.settings_outfits_appearance_xml_import_no_changes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                                .testTag("shape_import_preview_no_changes"),
                        )
                    }

                    is ShapeImportPreviewRow.Category -> {
                        val category = row.category
                        val diffs = effectiveChangedByCategory[category].orEmpty()
                        val isSelected = category in selectedCategories
                        val isExpanded = category in expandedCategories
                        val categoryLabel = shapeCategoryLabel(category)
                        val selectCategoryCd = stringResource(
                            R.string.settings_outfits_appearance_xml_import_select_cat_cd,
                            categoryLabel,
                        )

                        ThemedSurface(
                            shape = MaterialTheme.shapes.medium,
                            containerColor = cs.surfaceContainer,
                            borderColor = cs.outlineVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shape_import_cat_card_$category"),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(LocalLinkpointLook.current.sectionSurface)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ThemedCheckbox(
                                        checked = isSelected,
                                        onCheckedChange = { checked ->
                                            selectedCategories = if (checked) {
                                                selectedCategories + category
                                            } else {
                                                selectedCategories - category
                                            }
                                        },
                                        modifier = Modifier
                                            .semantics { contentDescription = selectCategoryCd }
                                            .testTag("shape_import_cat_checkbox_$category"),
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.settings_outfits_appearance_xml_import_category_header,
                                            categoryLabel,
                                            diffs.size,
                                        ),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isSelected) cs.onSurface else cs.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .linkpointHeading(),
                                    )
                                    ThemedIconButton(
                                        onClick = {
                                            expandedCategories = if (isExpanded) {
                                                expandedCategories - category
                                            } else {
                                                expandedCategories + category
                                            }
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("shape_import_cat_toggle_$category"),
                                        stateDescription = stringResource(
                                            if (isExpanded) {
                                                R.string.world_action_accordion_expanded
                                            } else {
                                                R.string.world_action_accordion_collapsed
                                            },
                                        ),
                                    ) {
                                        Icon(
                                            imageVector = if (isExpanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                                            contentDescription = if (isExpanded) {
                                                stringResource(
                                                    R.string.settings_outfits_appearance_xml_import_collapse_cat_cd,
                                                    categoryLabel,
                                                )
                                            } else {
                                                stringResource(
                                                    R.string.settings_outfits_appearance_xml_import_expand_cat_cd,
                                                    categoryLabel,
                                                )
                                            },
                                            tint = cs.onSurfaceVariant,
                                        )
                                    }
                                }

                                if (isExpanded) {
                                    for (diff in diffs) {
                                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                        ShapeSliderDiffRow(diff = diff)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private sealed interface ShapeImportPreviewRow {
    data object FileSummary : ShapeImportPreviewRow
    data object NoModifyBanner : ShapeImportPreviewRow
    data object SexChangeBanner : ShapeImportPreviewRow
    data object NoChanges : ShapeImportPreviewRow
    data class Category(val category: String) : ShapeImportPreviewRow
}

@Composable
private fun ShapeSliderDiffRow(diff: ShapeSliderDiff) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val effectiveFontScale = currentEffectiveFontScale()
    val sliderLabel = visualParamLabel(diff.spec)
    val beforeText = formatDiffSliderValue(diff, isAfter = false)
    val afterText = formatDiffSliderValue(diff, isAfter = true)
    val spokenDiff = stringResource(
        R.string.settings_outfits_appearance_xml_import_diff_cd,
        sliderLabel,
        beforeText,
        afterText,
    )
    val valueText = buildAnnotatedString {
        append(beforeText)
        append(" ")
        withStyle(SpanStyle(color = cs.primary, fontWeight = FontWeight.Medium)) {
            append("→ ")
            append(afterText)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = density.screenPadding,
                vertical = density.menuItemVerticalPadding,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = spokenDiff
            }
            .testTag("shape_import_diff_row_${diff.spec.id}"),
    ) {
        val stackVertically = shouldUseSingleColumnLayout(
            containerWidth = maxWidth,
            effectiveFontScale = effectiveFontScale,
            minTwoColumnWidth = NARROW_CARD_STACK_MIN_WIDTH,
            collapseFontScale = 1.3f,
        )
        if (stackVertically) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                Text(
                    text = sliderLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = sliderLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = density.textButtonHorizontalPadding)
                        .clearAndSetSemantics {},
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
    }
}

private fun formatDiffSliderValue(
    diff: ShapeSliderDiff,
    isAfter: Boolean,
): String {
    if (diff.spec.id == VisualParams.PARAM_ID_HOVER) {
        val normalized = if (isAfter) diff.afterNormalized else diff.beforeNormalized
        val meters = (-2.0f + normalized * 4.0f).let { if (abs(it) < 0.016f) 0f else it }
        return AccessibleControlsDefaults.formatSignedMeters(meters)
    }
    val pct = if (isAfter) diff.afterPercent else diff.beforePercent
    return "$pct%"
}
