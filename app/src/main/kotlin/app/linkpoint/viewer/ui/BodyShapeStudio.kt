package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant

/**
 * Shared reactive Body Shape editor content used both inside [OutfitsAppearanceScreen] and inside
 * the dockable [BodyShapeStudioSheet] half-sheet over [WorldScreen].
 */
@Composable
internal fun BodyShapeStudioContent(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    compactHeader: Boolean = false,
    onOpenLivePreview: (() -> Unit)? = null,
) {
    val selfId = host.session.selfId
    val appearanceRevision by host.session.scene.appearanceRevision.collectAsState()
    var editorState by remember(selfId) {
        mutableStateOf(BodyShapeEditorState.initial(host.session.scene.avatarAppearance(selfId)))
    }
    val categories = remember { VisualParams.SHAPE_CATEGORIES }
    var selectedCategory by rememberSaveable { mutableStateOf(categories.firstOrNull() ?: "Body") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var syncStatus by remember { mutableStateOf<String?>(null) }
    val cs = MaterialTheme.colorScheme

    val revertedMessage = stringResource(R.string.settings_outfits_appearance_reverted_shape)
    val resetMessage = stringResource(R.string.settings_outfits_appearance_reset_local_shape)
    val syncedMessage = stringResource(R.string.settings_outfits_appearance_synced_shape)

    LaunchedEffect(selfId, appearanceRevision) {
        val latest = host.session.scene.avatarAppearance(selfId)
        editorState = editorState.onAppearanceUpdate(latest)
    }

    fun applyParamsToScene(next: ByteArray) {
        if (selfId != null) {
            val prev = host.session.scene.avatarAppearance(selfId)
            host.session.scene.applyAvatarAppearance(
                avatarId = selfId,
                textureEntryBytes = ByteArray(0),
                visualParams = next,
                appearanceVersion = prev?.appearanceVersion ?: 1,
                cofVersion = prev?.cofVersion ?: 1,
                hoverHeight = prev?.hoverHeight ?: Vec3.ZERO,
            )
        }
    }

    val allGrouped = remember { VisualParams.EDITABLE_SLIDERS.groupBy { it.category } }
    val trimmedQuery = searchQuery.trim()
    val grouped = remember(trimmedQuery, selectedCategory) {
        if (trimmedQuery.isNotEmpty()) {
            filterShapeSliders(VisualParams.EDITABLE_SLIDERS, trimmedQuery)
        } else {
            val catSliders = allGrouped[selectedCategory].orEmpty()
            if (catSliders.isEmpty()) emptyMap() else mapOf(selectedCategory to catSliders)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = if (compactHeader) 8.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "shape_header") {
            if (compactHeader) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_outfits_appearance_live_shape_morphs),
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                    )
                    BodyShapeActionRow(
                        editorState = editorState,
                        onRevert = {
                            val nextState = editorState.onRevert()
                            editorState = nextState
                            applyParamsToScene(nextState.params)
                            syncStatus = revertedMessage
                        },
                        onResetNeutral = {
                            val nextState = editorState.onResetNeutral()
                            editorState = nextState
                            applyParamsToScene(nextState.params)
                            syncStatus = resetMessage
                        },
                        onSyncToGrid = {
                            host.session.syncAvatarAppearance(padVisualParams(editorState.params))
                            editorState = editorState.onSyncedToGrid()
                            syncStatus = syncedMessage
                        },
                    )
                    BodyShapeStatusBanner(
                        hydrated = editorState.hydrated,
                        syncStatus = syncStatus,
                    )
                }
            } else {
                ThemedToolPanel(
                    title = stringResource(R.string.settings_outfits_appearance_live_shape_morphs),
                    subtitle = stringResource(R.string.settings_outfits_appearance_live_shape_subtitle),
                    headerActions = {
                        if (onOpenLivePreview != null) {
                            ThemedHudChip(
                                label = stringResource(R.string.settings_outfits_appearance_live_3d_preview),
                                icon = Icons.Filled.ViewInAr,
                                active = true,
                                onClick = onOpenLivePreview,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 40.dp)
                                    .testTag("shape_open_live_preview"),
                            )
                        }
                    },
                ) {
                    BodyShapeActionRow(
                        editorState = editorState,
                        onRevert = {
                            val nextState = editorState.onRevert()
                            editorState = nextState
                            applyParamsToScene(nextState.params)
                            syncStatus = revertedMessage
                        },
                        onResetNeutral = {
                            val nextState = editorState.onResetNeutral()
                            editorState = nextState
                            applyParamsToScene(nextState.params)
                            syncStatus = resetMessage
                        },
                        onSyncToGrid = {
                            host.session.syncAvatarAppearance(padVisualParams(editorState.params))
                            editorState = editorState.onSyncedToGrid()
                            syncStatus = syncedMessage
                        },
                    )
                    BodyShapeStatusBanner(
                        hydrated = editorState.hydrated,
                        syncStatus = syncStatus,
                    )
                }
            }
        }

        item(key = "shape_search") {
            ThemedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        pluralStringResource(
                            R.plurals.settings_outfits_appearance_shape_search_placeholder,
                            VisualParams.EDITABLE_SLIDERS.size,
                            VisualParams.EDITABLE_SLIDERS.size,
                        ),
                    )
                },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.testTag("shape_slider_search_clear"),
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.settings_outfits_appearance_shape_search_clear_cd),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("shape_slider_search"),
            )
        }

        item(key = "shape_category_chips") {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shape_category_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(categories, key = { it }) { category ->
                    val count = allGrouped[category]?.size ?: 0
                    ThemedChip(
                        selected = trimmedQuery.isEmpty() && selectedCategory == category,
                        onClick = {
                            selectedCategory = category
                            if (searchQuery.isNotEmpty()) searchQuery = ""
                        },
                        label = { Text("$category ($count)") },
                        modifier = Modifier.testTag("shape_cat_chip_$category"),
                    )
                }
            }
        }

        if (grouped.isEmpty()) {
            item(key = "shape_no_matches") {
                Text(
                    text = stringResource(R.string.settings_outfits_appearance_shape_search_empty, trimmedQuery),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        } else {
            for ((category, sliders) in grouped) {
                item(key = "shape_cat_$category") {
                    ThemedSectionTitle("$category (${sliders.size})")
                }
                items(sliders, key = { it.id }) { spec ->
                    val value = VisualParams.readSlider(editorState.params, spec)
                    ThemedLabeledSlider(
                        label = if (trimmedQuery.isNotEmpty()) "${spec.label} (${spec.category})" else spec.label,
                        value = value,
                        onValueChange = { nextVal ->
                            val nextState = editorState.onSliderChanged(spec, nextVal)
                            editorState = nextState
                            applyParamsToScene(nextState.params)
                        },
                        valueRange = 0f..1f,
                        unit = SliderValueUnit.PERCENT,
                        enabled = editorState.hydrated,
                        sliderModifier = Modifier.testTag("shape_slider_${spec.id}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun BodyShapeActionRow(
    editorState: BodyShapeEditorState,
    onRevert: () -> Unit,
    onResetNeutral: () -> Unit,
    onSyncToGrid: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedButton(
            onClick = onRevert,
            variant = ThemedButtonVariant.OUTLINED,
            enabled = editorState.canRevert,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("shape_revert"),
        ) {
            Text(
                text = stringResource(R.string.settings_outfits_appearance_revert),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            onClick = onResetNeutral,
            variant = ThemedButtonVariant.OUTLINED,
            enabled = editorState.hydrated,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("shape_reset_defaults"),
        ) {
            Text(
                text = stringResource(R.string.settings_outfits_appearance_reset_neutral),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            onClick = onSyncToGrid,
            enabled = editorState.hydrated,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .testTag("shape_sync_grid"),
        ) {
            Icon(Icons.Filled.CloudDone, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.size(6.dp))
            Text(
                text = stringResource(R.string.settings_outfits_appearance_sync_to_grid),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BodyShapeStatusBanner(
    hydrated: Boolean,
    syncStatus: String?,
) {
    val cs = MaterialTheme.colorScheme
    if (!hydrated) {
        val hydratingText = stringResource(R.string.settings_outfits_appearance_hydrating_shape)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .testTag("shape_hydrating_status")
                .linkpointPoliteStatus(hydratingText, mergeDescendants = true),
        ) {
            CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
            Text(
                text = hydratingText,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
        }
    }
    syncStatus?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.labelMedium,
            color = cs.primary,
            modifier = Modifier.linkpointPoliteStatus(),
        )
    }
}

/**
 * Dockable half-sheet Body Shape Studio overlaid at the bottom of [WorldScreen] so residents can
 * orbit and view live 3D avatar morphs in the upper viewport while adjusting sliders below.
 */
@Composable
fun BodyShapeStudioSheet(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    var expanded by rememberSaveable { mutableStateOf(true) }
    val sheetModifier = if (expanded) {
        modifier
            .fillMaxWidth()
            .fillMaxHeight(0.55f)
            .testTag("body_shape_studio_sheet")
    } else {
        modifier
            .fillMaxWidth()
            .testTag("body_shape_studio_sheet")
    }

    Surface(
        modifier = sheetModifier,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = cs.surfaceContainer,
        border = BorderStroke(1.dp, cs.outlineVariant),
        tonalElevation = 4.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Centered drag handle
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(cs.outlineVariant),
                )
            }
            // Studio title bar with collapse/expand and close actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.settings_outfits_appearance_body_shape_studio),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("shape_sheet_toggle"),
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                        contentDescription = stringResource(
                            if (expanded) {
                                R.string.settings_outfits_appearance_collapse_sheet
                            } else {
                                R.string.settings_outfits_appearance_expand_sheet
                            },
                        ),
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("shape_sheet_close"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.settings_outfits_appearance_close_sheet),
                    )
                }
            }
            if (expanded) {
                BodyShapeStudioContent(
                    host = host,
                    compactHeader = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
