package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.GestureSoundboardPack
import app.linkpoint.viewer.data.GestureSoundboardState
import app.linkpoint.viewer.data.GestureTileColor
import app.linkpoint.viewer.data.GestureTileIcon
import app.linkpoint.viewer.data.GestureTileStyle
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.hudRecessedOverlaySurface
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveGrid
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveGridSection
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableReflowRowOrColumn
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioCombinedClickable
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedInteractiveState
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Display mode for [WorldGesturesSheet]. */
enum class WorldGesturesViewMode {
    SOUNDBOARD,
    LIST,
}

private sealed interface SoundboardCategoryFilter {
    data object All : SoundboardCategoryFilter
    data object Favorites : SoundboardCategoryFilter
    data object Recent : SoundboardCategoryFilter
    data class Pack(val packId: String) : SoundboardCategoryFilter
}

private data class SoundboardTileColors(
    val containerColor: Color,
    val contentColor: Color,
)

@Composable
private fun resolveTileColors(color: GestureTileColor): SoundboardTileColors {
    val cs = MaterialTheme.colorScheme
    return when (color) {
        GestureTileColor.DEFAULT -> SoundboardTileColors(
            containerColor = cs.surfaceContainerHigh,
            contentColor = cs.onSurface,
        )

        GestureTileColor.PRIMARY -> SoundboardTileColors(
            containerColor = cs.primaryContainer,
            contentColor = cs.onPrimaryContainer,
        )

        GestureTileColor.SECONDARY -> SoundboardTileColors(
            containerColor = cs.secondaryContainer,
            contentColor = cs.onSecondaryContainer,
        )

        GestureTileColor.TERTIARY -> SoundboardTileColors(
            containerColor = cs.tertiaryContainer,
            contentColor = cs.onTertiaryContainer,
        )

        GestureTileColor.ERROR -> SoundboardTileColors(
            containerColor = cs.errorContainer,
            contentColor = cs.onErrorContainer,
        )
    }
}

private fun resolveTileIcon(icon: GestureTileIcon): ImageVector = when (icon) {
    GestureTileIcon.DEFAULT -> LinkpointIcons.Media.Play
    GestureTileIcon.GESTURE_HAND -> LinkpointIcons.Avatar.GestureHand
    GestureTileIcon.SPARKLE -> LinkpointIcons.System.EffectsSparkle
    GestureTileIcon.FAVORITE -> LinkpointIcons.Action.Favorite
    GestureTileIcon.EMOJI -> LinkpointIcons.Comms.EmojiGesture
    GestureTileIcon.MUSIC -> LinkpointIcons.Media.AudioStream
    GestureTileIcon.BOLT -> LinkpointIcons.World.TeleportZap
    GestureTileIcon.CHAT -> LinkpointIcons.Comms.Chat
}

private data class SoundboardGridTileEntry(
    val sectionIndex: Int,
    val gesture: ActiveGesture,
    val usePrimaryTileTags: Boolean,
)

@Composable
private fun tileColorLabel(color: GestureTileColor): String = when (color) {
    GestureTileColor.DEFAULT -> stringResource(UiComponentsR.string.world_gestures_soundboard_color_default)
    GestureTileColor.PRIMARY -> stringResource(UiComponentsR.string.world_gestures_soundboard_color_primary)
    GestureTileColor.SECONDARY -> stringResource(UiComponentsR.string.world_gestures_soundboard_color_secondary)
    GestureTileColor.TERTIARY -> stringResource(UiComponentsR.string.world_gestures_soundboard_color_tertiary)
    GestureTileColor.ERROR -> stringResource(UiComponentsR.string.world_gestures_soundboard_color_error)
}

@Composable
private fun tileIconLabel(icon: GestureTileIcon): String = when (icon) {
    GestureTileIcon.DEFAULT -> stringResource(UiComponentsR.string.world_gestures_soundboard_icon_default)
    GestureTileIcon.GESTURE_HAND -> stringResource(UiComponentsR.string.world_gestures_soundboard_icon_hand)
    GestureTileIcon.SPARKLE -> stringResource(UiComponentsR.string.world_gestures_soundboard_icon_sparkle)
    GestureTileIcon.FAVORITE -> stringResource(UiComponentsR.string.world_gestures_soundboard_icon_star)
    GestureTileIcon.EMOJI -> stringResource(UiComponentsR.string.world_gestures_soundboard_icon_emoji)
    GestureTileIcon.MUSIC -> stringResource(UiComponentsR.string.world_gestures_soundboard_icon_music)
    GestureTileIcon.BOLT -> stringResource(UiComponentsR.string.world_gestures_soundboard_icon_bolt)
    GestureTileIcon.CHAT -> stringResource(UiComponentsR.string.world_gestures_soundboard_icon_chat)
}

/**
 * Touch-first adaptive 2/3-column Soundboard grid grouped by Favorites, Recent, and custom packs.
 * Single tap plays the active gesture; long-press opens the tile customization dialog to pin,
 * assign packs, and pick a semantic color/icon.
 */
@Composable
fun WorldGesturesSoundboardView(
    activeGestures: List<ActiveGesture>,
    soundboardState: GestureSoundboardState,
    gesturesEnabled: Boolean,
    onPlayActive: (ActiveGesture) -> Unit,
    onToggleFavorite: (UUID) -> Unit,
    onSetGestureInPack: (packId: String, gestureId: UUID, included: Boolean) -> Unit,
    onCreatePack: (name: String) -> Unit,
    onDeletePack: (packId: String) -> Unit,
    onSetTileStyle: (UUID, GestureTileStyle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    var selectedFilter by remember { mutableStateOf<SoundboardCategoryFilter>(SoundboardCategoryFilter.All) }
    var customizingGesture by remember { mutableStateOf<ActiveGesture?>(null) }
    var showCreatePackDialog by remember { mutableStateOf(false) }

    val activeById = remember(activeGestures) { activeGestures.associateBy { it.itemId } }
    val favoriteGestures = remember(activeById, soundboardState.favoriteIds) {
        soundboardState.favoriteIds.mapNotNull { activeById[it] }
    }
    val recentGestures = remember(activeById, soundboardState.recentUsedAtMs) {
        soundboardState.recentUsedAtMs.entries
            .sortedByDescending { it.value }
            .mapNotNull { activeById[it.key] }
    }

    // Reset filter to All if the currently selected custom pack was deleted.
    val activeFilter = when (val current = selectedFilter) {
        is SoundboardCategoryFilter.Pack -> if (soundboardState.packs.any { it.id == current.packId }) {
            current
        } else {
            SoundboardCategoryFilter.All
        }

        else -> current
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val useRow = !isCompactActionBarSpace(
                maxWidth = maxWidth,
                fontScale = currentEffectiveFontScale(),
            )
            MovableReflowRowOrColumn(
                useRow = useRow,
                horizontalSpacing = density.compactSpacing,
                verticalSpacing = density.compactSpacing,
                secondaryColumnModifier = { Modifier },
                primaryContent = { slotModifier ->
                    LinkpointHorizontalScrollStrip(
                        modifier = slotModifier
                            .selectableGroup()
                            .testTag("world_gestures_soundboard_filter_group"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        ThemedChip(
                            onClick = { selectedFilter = SoundboardCategoryFilter.All },
                            selected = activeFilter == SoundboardCategoryFilter.All,
                            label = { Text(stringResource(ViewerResourceBridge.stringResByName("world_gestures_filter_all", "All"))) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("world_gestures_soundboard_filter_all"),
                        )
                        ThemedChip(
                            onClick = { selectedFilter = SoundboardCategoryFilter.Favorites },
                            selected = activeFilter == SoundboardCategoryFilter.Favorites,
                            label = { Text(stringResource(UiComponentsR.string.world_gestures_soundboard_favorites)) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("world_gestures_soundboard_filter_favorites"),
                        )
                        ThemedChip(
                            onClick = { selectedFilter = SoundboardCategoryFilter.Recent },
                            selected = activeFilter == SoundboardCategoryFilter.Recent,
                            label = { Text(stringResource(UiComponentsR.string.world_gestures_soundboard_recent)) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("world_gestures_soundboard_filter_recent"),
                        )
                        for (pack in soundboardState.packs) {
                            ThemedChip(
                                onClick = { selectedFilter = SoundboardCategoryFilter.Pack(pack.id) },
                                selected = activeFilter == SoundboardCategoryFilter.Pack(pack.id),
                                label = { Text(pack.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("world_gestures_soundboard_filter_pack_${pack.id}"),
                            )
                        }
                    }
                },
                secondaryContent = { slotModifier ->
                    ThemedChip(
                        onClick = { showCreatePackDialog = true },
                        selected = null,
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Action.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = { Text(stringResource(UiComponentsR.string.world_gestures_soundboard_new_pack)) },
                        modifier = slotModifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("world_gestures_soundboard_new_pack_chip"),
                        playInteractionSound = false,
                    )
                },
            )
        }

        val visibleSections: List<Pair<String, List<ActiveGesture>>> = when (activeFilter) {
            SoundboardCategoryFilter.Favorites -> listOf(
                stringResource(UiComponentsR.string.world_gestures_soundboard_favorites) to favoriteGestures,
            )

            SoundboardCategoryFilter.Recent -> listOf(
                stringResource(UiComponentsR.string.world_gestures_soundboard_recent) to recentGestures,
            )

            is SoundboardCategoryFilter.Pack -> {
                val pack = soundboardState.packs.firstOrNull { it.id == activeFilter.packId }
                val packGestures = pack?.gestureIds?.mapNotNull { activeById[it] }.orEmpty()
                listOf((pack?.name.orEmpty()) to packGestures)
            }

            SoundboardCategoryFilter.All -> buildList {
                if (favoriteGestures.isNotEmpty()) {
                    val _ = add(stringResource(UiComponentsR.string.world_gestures_soundboard_favorites) to favoriteGestures)
                }
                if (recentGestures.isNotEmpty()) {
                    val _ = add(stringResource(UiComponentsR.string.world_gestures_soundboard_recent) to recentGestures)
                }
                for (pack in soundboardState.packs) {
                    val packGestures = pack.gestureIds.mapNotNull { activeById[it] }
                    if (packGestures.isNotEmpty()) {
                        val _ = add(pack.name to packGestures)
                    }
                }
                val _ = add(
                    stringResource(ViewerResourceBridge.stringResByName("world_gestures_active_section", "Active Gestures (%1\$d)"), activeGestures.size) to activeGestures,
                )
            }
        }

        val hasAnyTiles = visibleSections.any { it.second.isNotEmpty() }
        if (!hasAnyTiles) {
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("world_gestures_soundboard_empty", "No active gestures in this view. Activate gestures in List mode or long-press a tile to pin favorites.")),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("world_gestures_soundboard_empty"),
            )
        } else {
            val unifiedScroll = LocalCompactChromeUnifiedScroll.current
            val gridSections = visibleSections.mapIndexedNotNull { sectionIndex, (sectionTitle, gestures) ->
                if (gestures.isEmpty()) return@mapIndexedNotNull null
                val usePrimaryTileTags = sectionIndex == 0 || activeFilter != SoundboardCategoryFilter.All
                CompactChromeAdaptiveGridSection(
                    id = "sb_sec_${sectionIndex}_$sectionTitle",
                    items = gestures.map { gesture ->
                        SoundboardGridTileEntry(
                            sectionIndex = sectionIndex,
                            gesture = gesture,
                            usePrimaryTileTags = usePrimaryTileTags,
                        )
                    },
                    key = { entry -> "sb_tile_${entry.sectionIndex}_${entry.gesture.itemId}" },
                    header = if (sectionTitle.isNotBlank()) {
                        { ThemedSectionTitle(sectionTitle) }
                    } else {
                        null
                    },
                )
            }
            CompactChromeAdaptiveGrid(
                sections = gridSections,
                minCellSize = 112.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = false))
                    .testTag("world_gestures_soundboard_grid"),
                horizontalSpacing = density.listSpacing,
                verticalSpacing = density.listSpacing,
                contentPadding = PaddingValues(bottom = density.compactSpacing),
                maxColumns = 3,
            ) { entry ->
                val gesture = entry.gesture
                val isFav = gesture.itemId in soundboardState.favoriteIdSet
                GestureSoundboardTile(
                    gesture = gesture,
                    isFavorite = isFav,
                    style = soundboardState.tileStyleFor(gesture.itemId),
                    playEnabled = gesturesEnabled,
                    onPlay = { onPlayActive(gesture) },
                    onCustomize = { customizingGesture = gesture },
                    tileTag = if (entry.usePrimaryTileTags) {
                        "world_gesture_soundboard_tile_${gesture.itemId}"
                    } else {
                        "world_gesture_soundboard_tile_${entry.sectionIndex}_${gesture.itemId}"
                    },
                    customizeTag = if (entry.usePrimaryTileTags) {
                        "world_gesture_soundboard_customize_${gesture.itemId}"
                    } else {
                        "world_gesture_soundboard_customize_${entry.sectionIndex}_${gesture.itemId}"
                    },
                )
            }
        }
    }

    customizingGesture?.let { target ->
        GestureTileCustomizeDialog(
            gesture = target,
            isFavorite = target.itemId in soundboardState.favoriteIdSet,
            packs = soundboardState.packs,
            currentStyle = soundboardState.tileStyleFor(target.itemId),
            onToggleFavorite = { onToggleFavorite(target.itemId) },
            onTogglePack = { packId, included ->
                onSetGestureInPack(packId, target.itemId, included)
            },
            onCreatePack = onCreatePack,
            onDeletePack = onDeletePack,
            onSelectStyle = { style -> onSetTileStyle(target.itemId, style) },
            onDismiss = { customizingGesture = null },
        )
    }

    if (showCreatePackDialog) {
        CreateSoundboardPackDialog(
            onCreate = { name ->
                onCreatePack(name)
                showCreatePackDialog = false
            },
            onDismiss = { showCreatePackDialog = false },
        )
    }
}

@Composable
private fun GestureSoundboardTile(
    gesture: ActiveGesture,
    isFavorite: Boolean,
    style: GestureTileStyle,
    playEnabled: Boolean,
    onPlay: () -> Unit,
    onCustomize: () -> Unit,
    tileTag: String,
    customizeTag: String,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val fallbackName = stringResource(
        ViewerResourceBridge.stringResByName("world_gestures_fallback_name", "Gesture %1\$s"),
        gesture.itemId.toString().take(8),
    )
    val gestureName = gesture.name.ifBlank { gesture.trigger.ifBlank { fallbackName } }
    val colors = resolveTileColors(style.color)
    val tileCd = stringResource(UiComponentsR.string.world_gestures_soundboard_tile_cd, gestureName)
    val playActionLabel = stringResource(ViewerResourceBridge.stringResByName("world_gestures_play_cd", "Play %1\$s"), gestureName)
    val customizeActionLabel = stringResource(UiComponentsR.string.world_gestures_soundboard_customize_tile_cd, gestureName)
    val favoriteStateDescription = stringResource(UiComponentsR.string.world_gestures_soundboard_favorite_state)
    val disabledCustomizeAction = if (!playEnabled) {
        audioCustomAccessibilityAction(label = customizeActionLabel) {
            onCustomize()
            true
        }
    } else {
        null
    }

    val tileInteractionSource = remember { MutableInteractionSource() }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = colors.containerColor,
        contentColor = colors.contentColor,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 64.dp)
            .themedInteractiveState(
                interactionSource = tileInteractionSource,
                enabled = playEnabled,
                shape = LocalLinkpointLook.current.tileShape,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = tileCd
                if (isFavorite) {
                    stateDescription = favoriteStateDescription
                }
                if (disabledCustomizeAction != null) {
                    customActions = listOf(disabledCustomizeAction)
                }
            }
            .audioCombinedClickable(
                interactionSource = tileInteractionSource,
                indication = LocalIndication.current,
                enabled = playEnabled,
                onClickLabel = playActionLabel,
                role = Role.Button,
                onClick = onPlay,
                onLongClickLabel = customizeActionLabel,
                onLongClick = onCustomize,
            )
            .testTag(tileTag),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.listSpacing, vertical = density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = density.minTouchTarget - density.listSpacing),
                    horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = resolveTileIcon(style.icon),
                        contentDescription = null,
                        tint = colors.contentColor,
                        modifier = Modifier.size(18.dp),
                    )
                    if (isFavorite) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Favorite,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .size(16.dp)
                                .testTag("world_gesture_soundboard_fav_badge_${gesture.itemId}"),
                        )
                    }
                }
                Text(
                    text = gestureName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.contentColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (gesture.trigger.isNotBlank()) {
                    Text(
                        text = gesture.trigger,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedIconButton(
                onClick = onCustomize,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .minimumInteractiveComponentSize()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(customizeTag),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.Sliders,
                    contentDescription = customizeActionLabel,
                    tint = colors.contentColor,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun GestureTileCustomizeDialog(
    gesture: ActiveGesture,
    isFavorite: Boolean,
    packs: List<GestureSoundboardPack>,
    currentStyle: GestureTileStyle,
    onToggleFavorite: () -> Unit,
    onTogglePack: (packId: String, included: Boolean) -> Unit,
    onCreatePack: (String) -> Unit,
    onDeletePack: (String) -> Unit,
    onSelectStyle: (GestureTileStyle) -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val fallbackName = stringResource(
        ViewerResourceBridge.stringResByName("world_gestures_fallback_name", "Gesture %1\$s"),
        gesture.itemId.toString().take(8),
    )
    val gestureName = gesture.name.ifBlank { gesture.trigger.ifBlank { fallbackName } }
    var newPackName by remember { mutableStateOf("") }
    var pendingDeletePack by remember { mutableStateOf<GestureSoundboardPack?>(null) }
    val activePendingDeletePack = pendingDeletePack?.let { pending ->
        packs.firstOrNull { it.id == pending.id }
    }
    LaunchedEffect(packs, pendingDeletePack) {
        if (pendingDeletePack != null && activePendingDeletePack == null) {
            pendingDeletePack = null
        }
    }

    ThemedDialog(
        title = stringResource(UiComponentsR.string.world_gestures_soundboard_customize_title),
        subtitle = gestureName,
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_gesture_customize_done"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_gestures_done_selecting", "Done")))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("world_gesture_customize_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedButton(
                onClick = onToggleFavorite,
                variant = if (isFavorite) ThemedButtonVariant.OUTLINED else ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_gesture_customize_toggle_favorite")
                    .semantics { selected = isFavorite },
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Favorite,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Box(Modifier.size(density.compactSpacing))
                Text(
                    stringResource(
                        if (isFavorite) {
                            UiComponentsR.string.world_gestures_soundboard_unpin_favorite
                        } else {
                            UiComponentsR.string.world_gestures_soundboard_pin_favorite
                        },
                    ),
                )
            }

            ThemedSectionTitle(stringResource(UiComponentsR.string.world_gestures_soundboard_packs_section))
            if (packs.isNotEmpty()) {
                ThemedFlowActionRow(
                    horizontalSpacing = density.compactSpacing,
                    verticalSpacing = density.compactSpacing,
                ) {
                    for (pack in packs) {
                        val included = gesture.itemId in pack.gestureIds
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ThemedChip(
                                onClick = { onTogglePack(pack.id, !included) },
                                selected = included,
                                label = { Text(pack.name) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("world_gesture_customize_pack_${pack.id}"),
                            )
                            ThemedIconButton(
                                onClick = { pendingDeletePack = pack },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("world_gesture_customize_delete_pack_${pack.id}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(
                                        UiComponentsR.string.world_gestures_soundboard_pack_delete_cd,
                                        pack.name,
                                    ),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            AdaptiveCompactActionRow(
                spacing = density.compactSpacing,
                primaryAction = { actionModifier ->
                    ThemedTextField(
                        value = newPackName,
                        onValueChange = { newPackName = it },
                        singleLine = true,
                        label = { Text(stringResource(UiComponentsR.string.world_gestures_soundboard_pack_name_label)) },
                        placeholder = { Text(stringResource(UiComponentsR.string.world_gestures_soundboard_pack_name_placeholder)) },
                        modifier = actionModifier.testTag("world_gesture_customize_new_pack_input"),
                    )
                },
                secondaryAction = { actionModifier ->
                    ThemedButton(
                        onClick = {
                            val trimmed = newPackName.trim()
                            if (trimmed.isNotEmpty()) {
                                onCreatePack(trimmed)
                                newPackName = ""
                            }
                        },
                        enabled = newPackName.isNotBlank(),
                        variant = ThemedButtonVariant.TONAL,
                        modifier = actionModifier.testTag("world_gesture_customize_add_pack_btn"),
                    ) {
                        Text(stringResource(UiComponentsR.string.world_gestures_soundboard_pack_add))
                    }
                },
            )

            ThemedSectionTitle(stringResource(UiComponentsR.string.world_gestures_soundboard_tile_color_section))
            ThemedFlowActionRow(
                modifier = Modifier
                    .selectableGroup()
                    .testTag("world_gesture_customize_color_group"),
                horizontalSpacing = density.compactSpacing,
                verticalSpacing = density.compactSpacing,
            ) {
                for (color in GestureTileColor.entries) {
                    ThemedChip(
                        onClick = { onSelectStyle(currentStyle.copy(color = color)) },
                        selected = currentStyle.color == color,
                        label = { Text(tileColorLabel(color)) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("world_gesture_customize_color_${color.wireKey}"),
                    )
                }
            }

            ThemedSectionTitle(stringResource(UiComponentsR.string.world_gestures_soundboard_tile_icon_section))
            ThemedFlowActionRow(
                modifier = Modifier
                    .selectableGroup()
                    .testTag("world_gesture_customize_icon_group"),
                horizontalSpacing = density.compactSpacing,
                verticalSpacing = density.compactSpacing,
            ) {
                for (icon in GestureTileIcon.entries) {
                    ThemedChip(
                        onClick = { onSelectStyle(currentStyle.copy(icon = icon)) },
                        selected = currentStyle.icon == icon,
                        leadingIcon = {
                            Icon(
                                imageVector = resolveTileIcon(icon),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = { Text(tileIconLabel(icon)) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("world_gesture_customize_icon_${icon.wireKey}"),
                    )
                }
            }
        }
    }

    activePendingDeletePack?.let { pack ->
        ConfirmDestructiveDialog(
            title = stringResource(UiComponentsR.string.world_gestures_soundboard_pack_delete_confirm_title),
            message = stringResource(
                UiComponentsR.string.world_gestures_soundboard_pack_delete_confirm_message,
                pack.name,
            ),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_confirm_delete_action", "Delete")),
            onConfirm = {
                pendingDeletePack = null
                onDeletePack(pack.id)
            },
            onDismiss = { pendingDeletePack = null },
            confirmTestTag = "world_gesture_customize_delete_pack_confirm",
            dismissTestTag = "world_gesture_customize_delete_pack_cancel",
        )
    }
}

@Composable
private fun CreateSoundboardPackDialog(
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var packName by remember { mutableStateOf("") }
    ThemedDialog(
        title = stringResource(UiComponentsR.string.world_gestures_soundboard_new_pack),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = {
                    val trimmed = packName.trim()
                    if (trimmed.isNotEmpty()) {
                        onCreate(trimmed)
                    }
                },
                enabled = packName.isNotBlank(),
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_gesture_create_pack_confirm"),
            ) {
                Text(stringResource(UiComponentsR.string.world_gestures_soundboard_pack_add))
            }
        },
    ) {
        ThemedTextField(
            value = packName,
            onValueChange = { packName = it },
            singleLine = true,
            label = { Text(stringResource(UiComponentsR.string.world_gestures_soundboard_pack_name_label)) },
            placeholder = { Text(stringResource(UiComponentsR.string.world_gestures_soundboard_pack_name_placeholder)) },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("world_gesture_create_pack_input"),
        )
    }
}

/**
 * Compact one-tap Quick Soundboard floating pill/strip rendered above [WorldChatBar] when enabled
 * so residents can fire pinned favorite gestures without covering the 3D viewport.
 */
@Composable
fun WorldQuickSoundboardStripHost(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    barMinHeight: Dp = HUD_MIN_TOUCH_TARGET,
    recessed: Boolean = false,
    suppressed: Boolean = false,
) {
    if (suppressed) return
    val activeGestures by host.session.activeGestures.collectAsStateWithLifecycle()
    val gesturesEnabled by host.gesturesEnabled.collectAsStateWithLifecycle()
    val revision by host.gestureSoundboardStore.revision.collectAsStateWithLifecycle()
    val accountScope = host.activeAccountKey()
    val soundboardState by produceState(
        initialValue = GestureSoundboardState(),
        key1 = accountScope,
        key2 = revision,
    ) {
        value = withContext(GestureSoundboardIo.dispatcher) {
            host.gestureSoundboardStore.load(accountScope)
        }
    }
    if (!soundboardState.quickStripVisible || !gesturesEnabled || activeGestures.isEmpty()) return

    val activeById = remember(activeGestures) { activeGestures.associateBy { it.itemId } }
    val pinnedOrRecent = remember(activeGestures, activeById, soundboardState) {
        val pinned = soundboardState.favoriteIds.mapNotNull { activeById[it] }
        if (pinned.isNotEmpty()) {
            pinned
        } else {
            val recents = soundboardState.recentUsedAtMs.entries
                .sortedByDescending { it.value }
                .mapNotNull { activeById[it.key] }
            if (recents.isNotEmpty()) recents else activeGestures.take(6)
        }
    }
    if (pinnedOrRecent.isEmpty()) return

    WorldQuickSoundboardStrip(
        gestures = pinnedOrRecent,
        soundboardState = soundboardState,
        onPlayActive = { gesture ->
            val _ = runCatching { host.session.playGesture(gesture) }
            val usedAtMs = System.currentTimeMillis()
            host.scope.launch(GestureSoundboardIo.dispatcher) {
                val _ = host.gestureSoundboardStore.recordUsage(
                    accountScope = accountScope,
                    gestureId = gesture.itemId,
                    usedAtMs = usedAtMs,
                )
            }
        },
        onHide = {
            host.scope.launch(GestureSoundboardIo.dispatcher) {
                val _ = host.gestureSoundboardStore.setQuickStripVisible(accountScope, false)
            }
        },
        barMinHeight = barMinHeight,
        recessed = recessed,
        modifier = modifier,
    )
}

@Composable
fun WorldQuickSoundboardStrip(
    gestures: List<ActiveGesture>,
    soundboardState: GestureSoundboardState,
    onPlayActive: (ActiveGesture) -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
    barMinHeight: Dp = HUD_MIN_TOUCH_TARGET,
    recessed: Boolean = false,
) {
    if (gestures.isEmpty()) return
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val cs = MaterialTheme.colorScheme
    val resolvedChipMinSize = barMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val surfaceColor = if (recessed) {
        cs.hudRecessedOverlaySurface(look)
    } else {
        cs.hudOverlaySurface(look)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = LocalLinkpointLook.current.cardShape,
        containerColor = surfaceColor,
        contentColor = cs.onSurface,
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_quick_soundboard_strip"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.compactSpacing, vertical = density.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            val favoriteStateDescription = stringResource(UiComponentsR.string.world_gestures_soundboard_favorite_state)
            LinkpointHorizontalScrollStrip(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                for (gesture in gestures) {
                    val fallbackName = stringResource(
                        ViewerResourceBridge.stringResByName("world_gestures_fallback_name", "Gesture %1\$s"),
                        gesture.itemId.toString().take(8),
                    )
                    val label = gesture.name.ifBlank { gesture.trigger.ifBlank { fallbackName } }
                    val style = soundboardState.tileStyleFor(gesture.itemId)
                    val isFavorite = gesture.itemId in soundboardState.favoriteIdSet
                    ThemedChip(
                        onClick = { onPlayActive(gesture) },
                        selected = null,
                        leadingIcon = {
                            Icon(
                                imageVector = if (isFavorite && style.icon == GestureTileIcon.DEFAULT) {
                                    LinkpointIcons.Action.Favorite
                                } else {
                                    resolveTileIcon(style.icon)
                                },
                                contentDescription = null,
                                tint = if (isFavorite) contentCs.primary else contentCs.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = resolvedChipMinSize, minHeight = resolvedChipMinSize)
                            .semantics {
                                if (isFavorite) {
                                    stateDescription = favoriteStateDescription
                                }
                            }
                            .testTag("world_quick_soundboard_chip_${gesture.itemId}"),
                    )
                }
            }
            ThemedIconButton(
                onClick = onHide,
                modifier = Modifier
                    .defaultMinSize(minWidth = resolvedChipMinSize, minHeight = resolvedChipMinSize)
                    .minimumInteractiveComponentSize()
                    .testTag("world_quick_soundboard_hide"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = stringResource(UiComponentsR.string.world_gestures_soundboard_quick_strip_hide_cd),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
