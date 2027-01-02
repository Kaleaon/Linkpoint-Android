package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.RegionRestartAlertParser
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointExpandableSemantics
import app.linkpoint.viewer.ui.components.resolveThemedDropdownSelectorBorder
import app.linkpoint.viewer.ui.components.resolveViewportOverlayAccentBorder
import kotlinx.coroutines.delay
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Saved landmark entry selectable from the region restart evacuation sheet or Notification Center card. */
data class RegionRestartLandmarkOption(
    val itemId: UUID,
    val assetId: UUID,
    val name: String,
    val isFavorite: Boolean,
)

/**
 * Merges `favoriteLandmarks` (prioritized first) and `allLandmarks` into a deduplicated list of
 * teleportable landmark options, resolving inventory links via [inventory].
 */
fun buildRestartLandmarkOptions(
    favorites: List<InventoryItem>,
    allLandmarks: List<InventoryItem>,
    inventory: InventoryState,
    fallbackName: String,
): List<RegionRestartLandmarkOption> {
    val seenAssets = LinkedHashSet<UUID>()
    val seenItems = LinkedHashSet<UUID>()
    val result = ArrayList<RegionRestartLandmarkOption>(favorites.size + allLandmarks.size)

    fun addItem(item: InventoryItem, isFavorite: Boolean) {
        val resolvedAssetId = inventory.resolveItem(item).assetId ?: item.assetId ?: return
        if (resolvedAssetId == Messages.NULL_UUID) return
        if (!seenAssets.add(resolvedAssetId)) return
        if (!seenItems.add(item.id)) return
        val label = item.name.trim().ifEmpty { fallbackName }
        result += RegionRestartLandmarkOption(
            itemId = item.id,
            assetId = resolvedAssetId,
            name = label,
            isFavorite = isFavorite,
        )
    }

    for (fav in favorites) addItem(fav, isFavorite = true)
    for (lm in allLandmarks) addItem(lm, isFavorite = false)
    return result
}

/**
 * Ticks every 1 second while [restartAtMs] is in the future, returning remaining whole seconds
 * (clamped at `0L`), or `null` if [restartAtMs] is absent.
 */
@Composable
fun rememberRestartRemainingSeconds(
    restartAtMs: Long?,
    nowMsProvider: () -> Long = System::currentTimeMillis,
): Long? {
    fun computeRemaining(targetMs: Long?): Long? {
        if (targetMs == null) return null
        val diffMs = (targetMs - nowMsProvider()).coerceAtLeast(0L)
        return if (diffMs == 0L) 0L else (diffMs + 999L) / 1000L
    }

    var remaining by remember(restartAtMs) { mutableStateOf(computeRemaining(restartAtMs)) }

    LaunchedEffect(restartAtMs) {
        if (restartAtMs == null) {
            remaining = null
            return@LaunchedEffect
        }
        while (true) {
            val next = computeRemaining(restartAtMs) ?: 0L
            remaining = next
            if (next <= 0L) break
            delay(1_000L)
        }
    }

    return remaining
}

/**
 * Error-accented capsule countdown badge displaying tabular-numeral `MM:SS` remaining time.
 * Shared across the sticky top-overlay banner, blocking evacuation sheet, and Notification Center
 * card. Intentionally avoids `LiveRegionMode.Assertive` so TalkBack does not announce every
 * 1-second tick.
 */
@Composable
fun RegionRestartCountdownBadge(
    remainingSeconds: Long,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    testTagName: String = "region_restart_countdown",
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val formatted = RegionRestartAlertParser.formatCountdown(remainingSeconds)
    val cd = stringResource(UiComponentsR.string.region_restart_countdown_cd, formatted)
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        modifier = modifier
            .semantics(mergeDescendants = true) {
                contentDescription = cd
            }
            .testTag(testTagName),
        containerColor = cs.errorContainer,
        contentColor = cs.onErrorContainer,
        border = look.borderStroke(color = cs.error),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) density.listSpacing else density.cardPadding,
                vertical = if (compact) density.microSpacing else density.compactSpacing,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Status.PresenceAway,
                contentDescription = null,
                tint = cs.onErrorContainer,
                modifier = Modifier.size(if (compact) 16.dp else 18.dp),
            )
            Text(
                text = formatted,
                style = (if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium)
                    .copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = cs.onErrorContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
            )
        }
    }
}

/**
 * Sticky top-overlay region-restart countdown banner mounted at the top of [TopOverlayStack]
 * above floating alert and quick-reply toasts. Surfaces the shared error-accented capsule
 * [RegionRestartCountdownBadge] alongside 48dp Teleport Home, Stay, and Dismiss controls.
 */
@Composable
fun RegionRestartCountdownBanner(
    restartState: RegionRestartState,
    isConnected: Boolean,
    onTeleportHome: () -> Unit,
    onStay: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    nowMsProvider: () -> Long = System::currentTimeMillis,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val remainingSeconds = rememberRestartRemainingSeconds(
        restartAtMs = restartState.restartAtMs,
        nowMsProvider = nowMsProvider,
    )
    val regionLabel = restartState.regionName.trim()
    val headline = if (regionLabel.isNotEmpty()) {
        stringResource(ViewerResourceBridge.stringResByName("region_restart_title_region", "%1\$s is restarting"), regionLabel)
    } else {
        stringResource(ViewerResourceBridge.stringResByName("system_dialog_region_restart_fallback", "Region restart warning"))
    }
    val rawMessage = restartState.rawMessage.trim()
    val announcementText = if (rawMessage.isNotEmpty()) {
        stringResource(
            ViewerResourceBridge.stringResByName(
                "system_dialog_estate_message_announcement",
                "Estate message: %1\$s. %2\$s",
            ),
            headline,
            rawMessage,
        )
    } else {
        null
    }

    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        containerColor = cs.surfaceContainerHigh,
        border = resolveViewportOverlayAccentBorder(look, cs.error),
        modifier = modifier
            .fillMaxWidth()
            .testTag("region_restart_countdown_banner"),
    ) {
        val surfaceCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = density.cardPadding,
                    end = density.listSpacing,
                    top = density.listSpacing,
                    bottom = density.cardPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    tint = surfaceCs.error,
                    modifier = Modifier
                        .padding(top = density.microSpacing)
                        .size(20.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = headline,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = surfaceCs.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .then(
                                    if (rawMessage.isEmpty()) {
                                        Modifier.linkpointAssertiveAlert()
                                    } else {
                                        Modifier
                                    },
                                )
                                .testTag("region_restart_banner_headline"),
                        )
                        if (remainingSeconds != null) {
                            RegionRestartCountdownBadge(
                                remainingSeconds = remainingSeconds,
                                compact = true,
                                testTagName = "region_restart_banner_countdown",
                            )
                        }
                    }
                    if (rawMessage.isNotEmpty()) {
                        Text(
                            text = rawMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = surfaceCs.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .linkpointAssertiveAlert(announcement = announcementText)
                                .testTag("region_restart_banner_message"),
                        )
                    }
                }
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(
                            minWidth = density.minTouchTarget,
                            minHeight = density.minTouchTarget,
                        )
                        .testTag("region_restart_banner_dismiss"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("region_restart_dismiss", "Dismiss")),
                    )
                }
            }

            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = density.listSpacing),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.rowVerticalPadding),
            ) {
                ThemedButton(
                    onClick = onTeleportHome,
                    enabled = isConnected,
                    modifier = Modifier
                        .defaultMinSize(minHeight = density.minTouchTarget)
                        .testTag("region_restart_banner_teleport_home"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.Home,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(end = density.compactSpacing)
                            .size(18.dp),
                    )
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("region_restart_teleport_home", "Teleport Home")),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                ThemedButton(
                    onClick = onStay,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = density.minTouchTarget)
                        .testTag("region_restart_banner_stay"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("region_restart_stay", "Stay")))
                }
            }
        }
    }
}

/**
 * Saved landmark dropdown selector matching the approved Stitch dark Material 3 design with a
 * 48dp minimum touch target on both trigger and dropdown options.
 */
@Composable
fun RegionRestartLandmarkPicker(
    landmarks: List<RegionRestartLandmarkOption>,
    selectedLandmark: RegionRestartLandmarkOption?,
    onSelectLandmark: (RegionRestartLandmarkOption) -> Unit,
    modifier: Modifier = Modifier,
    selectorTestTag: String = "region_restart_landmark_selector",
    optionTagPrefix: String = "region_restart_landmark_option",
    showHelperCaption: Boolean = true,
) {
    if (landmarks.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val effectiveSelected = selectedLandmark ?: landmarks.first()
    var expanded by remember { mutableStateOf(false) }
    val selectorCd = stringResource(UiComponentsR.string.region_restart_landmark_selector_cd)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Text(
            text = stringResource(UiComponentsR.string.region_restart_evacuate_landmark_label),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = cs.onSurface,
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            ThemedSurface(
                onClick = { expanded = !expanded },
                selected = expanded,
                role = ThemedSurfaceRole.TILE,
                shape = look.inputShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = "$selectorCd: ${effectiveSelected.name}"
                    }
                    .linkpointExpandableSemantics(
                        expanded = expanded,
                        role = Role.DropdownList,
                    )
                    .testTag(selectorTestTag),
                containerColor = cs.surfaceContainerLowest,
                border = resolveThemedDropdownSelectorBorder(look = look, expanded = expanded),
                allowRuleBorderRouting = false,
                allowNeutralCardFillNormalization = false,
            ) {
                val contentCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.cardPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.World.LocationPlace,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = effectiveSelected.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            ThemedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.background(cs.surfaceContainerHigh),
            ) {
                val frostedCs = MaterialTheme.colorScheme
                landmarks.forEach { option ->
                    val isSelected = option.assetId == effectiveSelected.assetId
                    ThemedDropdownMenuItem(
                        selected = isSelected,
                        text = {
                            Text(
                                text = option.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isSelected) frostedCs.primary else frostedCs.onSurface,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.World.LocationPlace,
                                contentDescription = null,
                                tint = if (isSelected) frostedCs.primary else frostedCs.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        onClick = {
                            onSelectLandmark(option)
                            expanded = false
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${optionTagPrefix}_${option.assetId}"),
                    )
                }
            }
        }
        if (showHelperCaption) {
            Text(
                text = if (effectiveSelected.isFavorite) {
                    stringResource(UiComponentsR.string.region_restart_from_favorites)
                } else {
                    stringResource(UiComponentsR.string.region_restart_from_my_landmarks)
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

/**
 * Compact live countdown and landmark evacuation section embedded inside active region restart
 * cards in Notification Center so residents who closed the sheet can still evacuate.
 */
@Composable
fun NotificationRegionRestartEvacuationSection(
    item: NotificationRecord,
    restartState: RegionRestartState?,
    landmarks: List<RegionRestartLandmarkOption>,
    isConnected: Boolean,
    onTeleportToLandmark: (RegionRestartLandmarkOption) -> Unit,
    onTeleportHome: () -> Unit,
    onStay: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    nowMsProvider: () -> Long = System::currentTimeMillis,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val remainingSeconds = rememberRestartRemainingSeconds(
        restartAtMs = restartState?.restartAtMs,
        nowMsProvider = nowMsProvider,
    )
    var selectedLandmarkId by remember(item.id) { mutableStateOf<UUID?>(null) }
    val selectedLandmark = remember(landmarks, selectedLandmarkId) {
        landmarks.firstOrNull { it.assetId == selectedLandmarkId } ?: landmarks.firstOrNull()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = density.rowVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        if (remainingSeconds != null) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                val regionLabel = restartState?.regionName?.takeIf { it.isNotBlank() }
                if (regionLabel != null) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("region_restart_title_region", "%1\$s is restarting"), regionLabel),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        modifier = Modifier.testTag("notif_region_restart_region_title"),
                    )
                }
                RegionRestartCountdownBadge(
                    remainingSeconds = remainingSeconds,
                    compact = true,
                    testTagName = "notif_region_restart_countdown",
                )
            }
        }

        if (landmarks.isNotEmpty() && selectedLandmark != null) {
            RegionRestartLandmarkPicker(
                landmarks = landmarks,
                selectedLandmark = selectedLandmark,
                onSelectLandmark = { selectedLandmarkId = it.assetId },
                selectorTestTag = "notif_region_restart_landmark_selector",
                optionTagPrefix = "notif_region_restart_landmark_option",
                showHelperCaption = false,
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.rowVerticalPadding),
        ) {
            if (selectedLandmark != null) {
                ThemedButton(
                    onClick = { onTeleportToLandmark(selectedLandmark) },
                    enabled = isConnected,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("notif_region_restart_teleport_landmark"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("region_restart_teleport_landmark", "Teleport to Landmark")))
                }
            }
            ThemedButton(
                onClick = onTeleportHome,
                enabled = isConnected,
                variant = if (selectedLandmark != null) ThemedButtonVariant.OUTLINED else ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("notif_region_restart_teleport_home"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("region_restart_teleport_home", "Teleport Home")))
            }
            ThemedButton(
                onClick = onStay,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("notif_region_restart_stay"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("region_restart_stay", "Stay")))
            }
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("notif_region_restart_dismiss"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("region_restart_dismiss", "Dismiss")))
            }
        }
    }
}
