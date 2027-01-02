package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.TelehubState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.math.floor
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private const val MAX_NEARBY_OBJECT_PROPERTY_REQUESTS = 24
private const val TELEHUB_SCENE_COALESCE_MS = 120L

internal data class NearbyTelehubObject(
    val localId: Long,
    val fullId: UUID,
    val name: String,
    val hasResolvedName: Boolean,
    val distanceMeters: Float?,
)

private fun normalizeZero(value: Float): Float = if (value == 0f) 0f else value

/** Quantizes a world position to 1.0 m cells while preserving `null` when position is unavailable. */
internal fun quantizeTelehubAgentPosition1m(pos: Vec3?): Vec3? = pos?.let {
    Vec3(
        x = normalizeZero(floor(it.x)),
        y = normalizeZero(floor(it.y)),
        z = normalizeZero(floor(it.z)),
    )
}

private fun <T> Flow<T>.coalesceTelehubUpdates(
    windowMillis: Long = TELEHUB_SCENE_COALESCE_MS,
): Flow<T> = flow {
    var isFirst = true
    distinctUntilChanged()
        .conflate()
        .collect { value ->
            emit(value)
            if (isFirst) {
                isFirst = false
            } else if (windowMillis > 0L) {
                delay(windowMillis)
            }
        }
}.distinctUntilChanged()

internal fun buildNearbyTelehubObjects(
    scene: SceneStore,
    objectProperties: Map<UUID, ObjectPropertiesInfo>,
    agentPosition: Vec3?,
    collator: Comparator<String>,
): List<NearbyTelehubObject> {
    val candidates = ArrayList<NearbyTelehubObject>()
    scene.forEachObject { obj ->
        if (obj.isAvatar || obj.attachmentPoint != 0 || obj.parentId != 0L) return@forEachObject
        val fullId = obj.fullId ?: return@forEachObject
        if (fullId == Messages.NULL_UUID) return@forEachObject
        val resolvedName = objectProperties[fullId]?.name?.takeIf { it.isNotBlank() }
        val fallbackName = obj.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
            ?: fullId.toString().take(8)
        val worldPos = scene.worldTransform(obj)?.first ?: obj.position
        val dist = agentPosition?.let { myPos -> (worldPos - myPos).length() }
        candidates += NearbyTelehubObject(
            localId = obj.localId,
            fullId = fullId,
            name = resolvedName ?: fallbackName,
            hasResolvedName = resolvedName != null,
            distanceMeters = dist,
        )
    }
    candidates.sortWith(
        compareBy<NearbyTelehubObject> { it.distanceMeters ?: Float.MAX_VALUE }
            .thenBy(collator) { it.name },
    )
    return candidates
}

@Composable
fun EstateTelehubDialog(
    host: ViewerHost,
    isConnected: Boolean,
    canManageEstate: Boolean,
    disconnectedMsg: String,
    onDismiss: () -> Unit,
    onStatus: (String) -> Unit,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val listSpacing = densityTokens.listSpacing
    val sectionSpacing = (listSpacing * 1.5f).coerceAtLeast(10.dp)
    val compactSpacing = (listSpacing * 0.5f).coerceAtLeast(2.dp)
    val context = LocalContext.current
    val locale = Locale.getDefault()
    val collator = remember(locale) { LocaleCollation.stringComparator(locale) }
    val canEdit = isConnected && canManageEstate

    val telehubState by host.session.telehubState.collectAsStateWithLifecycle()

    val initialSceneRevision = remember(host.session) { host.session.scene.structuralRevision.value }
    val coalescedSceneRevisionFlow = remember(host.session) {
        host.session.scene.structuralRevision.coalesceTelehubUpdates()
    }
    val sceneRevision by coalescedSceneRevisionFlow.collectAsStateWithLifecycle(
        initialValue = initialSceneRevision,
    )

    val initialObjectProperties = remember(host.session) { host.session.objectProperties.value }
    val coalescedObjectPropertiesFlow = remember(host.session) {
        host.session.objectProperties.coalesceTelehubUpdates()
    }
    val objectProperties by coalescedObjectPropertiesFlow.collectAsStateWithLifecycle(
        initialValue = initialObjectProperties,
    )

    val initialQuantizedAgentPosition = remember(host.session) {
        quantizeTelehubAgentPosition1m(host.session.agentPosition.value)
    }
    val quantizedAgentPositionFlow = remember(host.session) {
        host.session.agentPosition
            .map(::quantizeTelehubAgentPosition1m)
            .distinctUntilChanged()
    }
    val agentPosition by quantizedAgentPositionFlow.collectAsStateWithLifecycle(
        initialValue = initialQuantizedAgentPosition,
    )

    var searchQuery by remember { mutableStateOf("") }
    var selectedObjectId by remember { mutableStateOf<UUID?>(null) }
    var confirmDisconnect by remember { mutableStateOf(false) }

    val nearbyObjects by produceState<List<NearbyTelehubObject>>(
        initialValue = emptyList(),
        keys = arrayOf(host.session, sceneRevision, objectProperties, agentPosition, collator, computeDispatcher),
    ) {
        value = withContext(computeDispatcher) {
            buildNearbyTelehubObjects(
                scene = host.session.scene,
                objectProperties = objectProperties,
                agentPosition = agentPosition,
                collator = collator,
            )
        }
    }

    val requestedPropertyLocalIds = remember(host.session, isConnected) { mutableSetOf<Long>() }

    LaunchedEffect(host.session, isConnected, nearbyObjects) {
        if (!isConnected) return@LaunchedEffect
        var requested = 0
        for (candidate in nearbyObjects) {
            if (requested >= MAX_NEARBY_OBJECT_PROPERTY_REQUESTS) break
            if (!candidate.hasResolvedName && candidate.localId > 0L && requestedPropertyLocalIds.add(candidate.localId)) {
                host.session.requestObjectProperties(candidate.localId, candidate.fullId)
                requested++
            }
        }
    }

    val filteredObjects = remember(nearbyObjects, searchQuery, locale) {
        val q = searchQuery.trim().lowercase(locale)
        if (q.isEmpty()) {
            nearbyObjects
        } else {
            nearbyObjects.filter {
                it.name.lowercase(locale).contains(q) || it.fullId.toString().lowercase(locale).contains(q)
            }
        }
    }

    val selectedCandidate = remember(nearbyObjects, selectedObjectId) {
        selectedObjectId?.let { id -> nearbyObjects.firstOrNull { it.fullId == id } }
    }

    val canAddSpawnPoint = canEdit &&
        telehubState.isConnected &&
        selectedCandidate != null &&
        telehubState.spawnPoints.size < TelehubState.MAX_SPAWNPOINTS

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.settings_estate_telehub_title),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        closeTestTag = "estate_telehub_close_btn",
        modifier = Modifier.testTag("estate_telehub_dialog"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(sectionSpacing),
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(columnScope = this),
        ) {
            if (!canManageEstate) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureWorldToolsR.string.settings_estate_admin_read_only_notice),
                    tone = StatusBadgeTone.NEUTRAL,
                    icon = LinkpointIcons.Status.Info,
                    modifier = Modifier.testTag("estate_telehub_read_only_banner"),
                )
            }

            // 1. Connected Telehub status card
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = contentCs.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus(mergeDescendants = false)
                    .testTag("estate_telehub_status_card"),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                    modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
                ) {
                    when {
                        !telehubState.loaded -> {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.settings_estate_telehub_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier.testTag("estate_telehub_loading_text"),
                            )
                        }

                        telehubState.isConnected -> {
                            val hubDisplayName = telehubState.objectName.ifBlank { "—" }
                            val hubCoordsText = formatTelehubCoords(telehubState.position, locale)
                            Column(verticalArrangement = Arrangement.spacedBy(compactSpacing)) {
                                Text(
                                    text = hubDisplayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("estate_telehub_connected_name"),
                                )
                                Text(
                                    text = hubCoordsText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = contentCs.onSurfaceVariant,
                                    modifier = Modifier.testTag("estate_telehub_connected_coords"),
                                )
                            }
                            ThemedButton(
                                onClick = { confirmDisconnect = true },
                                variant = ThemedButtonVariant.OUTLINED,
                                enabled = canEdit,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = contentCs.error,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("estate_telehub_disconnect_btn"),
                            ) {
                                Text(stringResource(FeatureWorldToolsR.string.settings_estate_telehub_disconnect))
                            }
                        }

                        else -> {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.settings_estate_telehub_none_connected),
                                style = MaterialTheme.typography.titleMedium,
                                color = contentCs.onSurface,
                                modifier = Modifier.testTag("estate_telehub_empty_title"),
                            )
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.settings_estate_telehub_none_connected_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 2. Select Nearby Object section
            Column(
                verticalArrangement = Arrangement.spacedBy(listSpacing),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("settings_estate_telehub_select_nearby_object", "Select Nearby Object")),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    modifier = Modifier.linkpointHeading(),
                )
                ThemedSearchTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    accessibilityLabel = stringResource(FeatureWorldToolsR.string.settings_estate_telehub_search_placeholder),
                    placeholder = { Text(stringResource(FeatureWorldToolsR.string.settings_estate_telehub_search_placeholder)) },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("estate_telehub_object_search"),
                )

                if (filteredObjects.isEmpty()) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = contentCs.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(
                                if (nearbyObjects.isEmpty()) {
                                    FeatureWorldToolsR.string.settings_estate_telehub_no_nearby_objects
                                } else {
                                    FeatureWorldToolsR.string.settings_estate_telehub_no_matching_objects
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = LocalLinkpointLook.current,
                                        defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                                    ),
                                    vertical = LocalLinkpointDensity.current.cardPadding,
                                )
                                .linkpointPoliteStatus()
                                .testTag("estate_telehub_no_objects_text"),
                        )
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(compactSpacing),
                        modifier = Modifier
                            .fillMaxWidth()
                            .adaptiveViewportMaxHeight(
                                viewportFraction = 0.40f,
                                minCapFloor = 140.dp,
                                fallbackMaxHeight = 260.dp,
                            )
                            .selectableGroup()
                            .testTag("estate_telehub_nearby_objects_list"),
                    ) {
                        items(
                            items = filteredObjects,
                            key = { candidate -> candidate.fullId },
                        ) { candidate ->
                            val isSelected = candidate.fullId == selectedObjectId
                            val label = if (candidate.distanceMeters != null) {
                                val distText = stringResource(
                                    ViewerResourceBridge.stringResByName("world_unit_meters_format", "%1\$s m"),
                                    LocaleFormatters.formatInteger(candidate.distanceMeters.roundToInt(), locale),
                                )
                                "${candidate.name} · $distText"
                            } else {
                                candidate.name
                            }
                            ThemedButton(
                                onClick = { selectedObjectId = candidate.fullId },
                                variant = if (isSelected) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                                selected = isSelected,
                                contentPadding = PaddingValues(
                                    horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                                    vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("estate_telehub_object_item_${candidate.fullId}"),
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }

            // 3. Connect Telehub and Add Spawnpoint actions (stacks vertically on compact/large font)
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(FeatureWorldToolsR.string.settings_estate_telehub_connect),
                        onClick = {
                            val target = selectedCandidate ?: return@AdaptiveCardButtonAction
                            if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                    host.session.connectTelehub(target.fullId)
                                }
                            ) {
                                onStatus(
                                    context.getString(FeatureWorldToolsR.string.settings_estate_telehub_status_connected, target.name),
                                )
                            }
                        },
                        enabled = canEdit && selectedCandidate != null,
                        variant = ThemedButtonVariant.TONAL,
                        testTag = "estate_telehub_connect_btn",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(FeatureWorldToolsR.string.settings_estate_telehub_add_spawnpoint),
                        onClick = {
                            val target = selectedCandidate ?: return@AdaptiveCardButtonAction
                            if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                    host.session.addTelehubSpawnPoint(target.fullId)
                                }
                            ) {
                                onStatus(
                                    context.getString(
                                        FeatureWorldToolsR.string.settings_estate_telehub_status_spawnpoint_added,
                                        target.name,
                                    ),
                                )
                            }
                        },
                        enabled = canAddSpawnPoint,
                        variant = ThemedButtonVariant.PRIMARY,
                        testTag = "estate_telehub_add_spawnpoint_btn",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = listSpacing,
                verticalSpacing = listSpacing,
            )

            // 4. Spawnpoints (N / 16) section
            Column(
                verticalArrangement = Arrangement.spacedBy(compactSpacing),
                modifier = Modifier.fillMaxWidth(),
            ) {
                val countText = LocaleFormatters.formatInteger(telehubState.spawnPoints.size, locale)
                val maxText = LocaleFormatters.formatInteger(TelehubState.MAX_SPAWNPOINTS, locale)
                Text(
                    text = stringResource(FeatureWorldToolsR.string.settings_estate_telehub_spawnpoints_header, countText, maxText),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    modifier = Modifier
                        .linkpointHeading()
                        .testTag("estate_telehub_spawnpoints_header"),
                )

                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = contentCs.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("estate_telehub_spawnpoints_card"),
                ) {
                    if (telehubState.spawnPoints.isEmpty()) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.settings_estate_telehub_no_spawnpoints),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = LocalLinkpointLook.current,
                                        defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                                    ),
                                    vertical = LocalLinkpointDensity.current.cardPadding,
                                )
                                .testTag("estate_telehub_no_spawnpoints_text"),
                        )
                    } else {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            telehubState.spawnPoints.forEachIndexed { index, sp ->
                                if (index > 0) {
                                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                }
                                val displayIndex = LocaleFormatters.formatInteger(index + 1, locale)
                                val coordsText = formatTelehubCoords(sp, locale)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .padding(start = LocalLinkpointDensity.current.menuItemHorizontalPadding, end = LocalLinkpointDensity.current.microSpacing)
                                        .testTag("estate_telehub_spawnpoint_row_$index"),
                                ) {
                                    Text(
                                        text = "$displayIndex · $coordsText",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = contentCs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    ThemedIconButton(
                                        onClick = {
                                            if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                                    host.session.removeTelehubSpawnPoint(index)
                                                }
                                            ) {
                                                onStatus(
                                                    context.getString(
                                                        FeatureWorldToolsR.string.settings_estate_telehub_status_spawnpoint_removed,
                                                        displayIndex,
                                                    ),
                                                )
                                            }
                                        },
                                        enabled = canEdit,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("estate_telehub_remove_spawnpoint_$index"),
                                    ) {
                                        val stateTokens = rememberThemedControlStateTokens()
                                        Icon(
                                            imageVector = LinkpointIcons.Action.Trash,
                                            contentDescription = stringResource(
                                                FeatureWorldToolsR.string.settings_estate_telehub_remove_spawnpoint_cd,
                                                displayIndex,
                                            ),
                                            tint = if (canEdit) contentCs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                                            modifier = Modifier.size(20.dp),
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

    if (confirmDisconnect) {
        val hubLabel = telehubState.objectName.ifBlank { "—" }
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.settings_estate_telehub_disconnect_confirm_title),
            message = stringResource(FeatureWorldToolsR.string.settings_estate_telehub_disconnect_confirm_message, hubLabel),
            confirmLabel = stringResource(FeatureWorldToolsR.string.settings_estate_telehub_disconnect_confirm_action),
            confirmTestTag = "estate_telehub_disconnect_confirm_btn",
            dismissTestTag = "estate_telehub_disconnect_dismiss_btn",
            onDismiss = { confirmDisconnect = false },
            onConfirm = {
                confirmDisconnect = false
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.disconnectTelehub()
                    }
                ) {
                    onStatus(context.getString(FeatureWorldToolsR.string.settings_estate_telehub_status_disconnected))
                }
            },
        )
    }
}

@Composable
private fun formatTelehubCoords(pos: Vec3, locale: Locale): String {
    val x = LocaleFormatters.formatDecimal(pos.x, decimals = 1, locale = locale)
    val y = LocaleFormatters.formatDecimal(pos.y, decimals = 1, locale = locale)
    val z = LocaleFormatters.formatDecimal(pos.z, decimals = 1, locale = locale)
    return stringResource(ViewerResourceBridge.stringResByName("world_unit_meters_format", "%1\$s m"), "$x, $y, $z")
}
