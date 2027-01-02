package app.linkpoint.viewer.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalColorVisionMode
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RadarChromeProfile
import app.linkpoint.viewer.theme.RadarCrosshairStyle
import app.linkpoint.viewer.theme.RadarPerimeterStyle
import app.linkpoint.viewer.theme.RadarRingStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.TacticalStrokeTokens
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.resolveTacticalStrokeTokens
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberHighContrastEnabled
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.resolvePipBoyRadarRingColors
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.hypot

@Composable
internal fun RadarPlotPanel(
    host: ViewerHost,
    uiState: RadarUiState,
    modifier: Modifier,
    portraitLayout: Boolean = false,
    portraitScopeSize: Dp = 120.dp,
    chipBelowScope: Boolean = false,
    collapseToggle: (@Composable () -> Unit)? = null,
    onRadarPlotRecompose: (() -> Unit)?,
    nearby: List<NearbyAvatar>,
    contactSetState: ContactSetState,
    avatarMarkColors: Map<UUID, MiniMapMarkColor>,
    isObjectMode: Boolean,
    refPos: Vec3,
    nearbyObjects: List<AreaSearchItem>,
    mutedIds: Set<UUID>,
    hideNames: Boolean,
    hideLocation: Boolean,
    decorativeMotionAllowed: Boolean,
    tapToTeleportMode: Boolean,
    onTapToTeleportModeChange: (Boolean) -> Unit,
    listState: LazyListState,
    objectListState: LazyListState,
    uiScope: CoroutineScope,
    friendIdSet: Set<UUID>,
    displayedNearby: List<NearbyAvatar>,
    selectedAvatar: NearbyAvatar?,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val primary = cs.primary
    val okColor = lp.ok
    val selfFill = cs.primary
    val mod = modifier
    with(uiState) {
        if (onRadarPlotRecompose != null) {
            onRadarPlotRecompose()
        }
        val agentPos by host.session.agentPosition.collectAsStateWithLifecycle()
        val selfPosArray = remember(agentPos) {
            agentPos?.let { floatArrayOf(it.x, it.y, it.z) }
        }
        val selfX = agentPos?.x ?: refPos.x
        val selfY = agentPos?.y ?: refPos.y
        val selfZ = agentPos?.z ?: refPos.z
        val radarSummary = remember(isObjectMode, nearby, nearbyObjects, friendIdSet, mutedIds, agentPos) {
            if (isObjectMode) {
                RadarAccessibility.summarizeRadarObjects(
                    nearbyObjects = nearbyObjects,
                    selfPosition = selfPosArray,
                )
            } else {
                RadarAccessibility.summarizeRadar(
                    nearby = nearby,
                    selfPosition = selfPosArray,
                    friendIds = friendIdSet,
                    mutedIds = mutedIds,
                )
            }
        }.asString()
        val nearestAvatar = remember(nearby, agentPos) {
            RadarAccessibility.findNearestAvatar(nearby, selfPosArray)
        }
        val nearestObject = remember(nearbyObjects) {
            RadarAccessibility.findNearestObject(nearbyObjects)
        }
        val nearestDistMeters: Float? = if (isObjectMode) {
            nearestObject?.distanceMeters
        } else {
            nearestAvatar?.let { av ->
                av.distance?.takeIf { it.isFinite() && it >= 0.0 }?.toFloat()
                    ?: hypot((av.x - selfX).toDouble(), (av.y - selfY).toDouble()).toFloat()
            }
        }
        val nearestBandLabel = nearestDistMeters?.let { dist ->
            when (RadarAccessibility.classifyDistanceBand(dist)) {
                RadarDistanceBand.WHISPER -> stringResource(R.string.radar_band_whisper)
                RadarDistanceBand.CHAT -> stringResource(R.string.radar_band_chat)
                RadarDistanceBand.SHOUT -> stringResource(R.string.radar_band_shout)
                RadarDistanceBand.OUT_OF_RANGE -> stringResource(R.string.radar_band_far)
            }
        }
        val nearestMeters = nearestDistMeters?.let {
            RadarAccessibility.saturatingRoundedMeters(it)
        }
        val nearestReadoutText = if (nearestMeters != null && nearestBandLabel != null) {
            stringResource(R.string.radar_nearest_readout, nearestMeters, nearestBandLabel)
        } else {
            stringResource(R.string.radar_nearest_none)
        }
        val motion = rememberEffectiveLinkpointMotion()
        val pulseMotionActive = decorativeMotionAllowed && !motion.isMotionCollapsed
        val pulseScaleState: State<Float>?
        val pulseAlphaState: State<Float>?
        if (pulseMotionActive) {
            val infiniteTransition = rememberInfiniteTransition(label = "radar_self_pulse")
            pulseScaleState = infiniteTransition.animateFloat(
                initialValue = 1f,
                targetValue = 2.6f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "radar_self_pulse_scale",
            )
            pulseAlphaState = infiniteTransition.animateFloat(
                initialValue = 0.65f,
                targetValue = 0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "radar_self_pulse_alpha",
            )
        } else {
            pulseScaleState = null
            pulseAlphaState = null
        }

        val look = LocalLinkpointLook.current
        val listSpacing = look.densityTokens.listSpacing
        val onSelectAvatar: (UUID) -> Unit = { avatarId ->
            selectedAvatarId = avatarId
            val idx = displayedNearby.indexOfFirst { it.id == avatarId }
            if (idx >= 0) {
                uiScope.launch { listState.animateScrollToItem(idx) }
            }
        }
        val onSelectObject: (Long) -> Unit = { localId ->
            selectedObjectLocalId = localId
            val idx = nearbyObjects.indexOfFirst { it.localId == localId }
            if (idx >= 0) {
                uiScope.launch { objectListState.animateScrollToItem(idx) }
            }
        }

        val tertiary = cs.tertiary
        val highContrast = rememberHighContrastEnabled()
        val legendSurfaceColor = cs.surfaceContainer
        val legendColors = remember(primary, okColor, tertiary, legendSurfaceColor, highContrast) {
            resolveRadarRingLegendColors(
                primary = primary,
                okColor = okColor,
                tertiary = tertiary,
                legendSurfaceColor = legendSurfaceColor,
                highContrast = highContrast,
            )
        }
        val legendWhisperColor = legendColors.whisper
        val legendChatColor = legendColors.chat
        val legendShoutColor = legendColors.shout

        val scopeFrame: @Composable (Dp, Boolean) -> Unit = { scopeSize, compactScope ->
            RadarScope(
                host = host,
                nearby = nearby,
                contactSetState = contactSetState,
                avatarMarkColors = avatarMarkColors,
                friendIdSet = friendIdSet,
                mutedIds = mutedIds,
                hideNames = hideNames,
                hideLocation = hideLocation,
                tapToTeleportMode = tapToTeleportMode,
                isObjectMode = isObjectMode,
                nearbyObjects = nearbyObjects,
                selectedAvatar = selectedAvatar,
                selectedObjectLocalId = selectedObjectLocalId,
                selfX = selfX,
                selfY = selfY,
                selfZ = selfZ,
                radarSummary = radarSummary,
                nearestAvatar = nearestAvatar,
                nearestObject = nearestObject,
                nearestReadoutText = nearestReadoutText,
                pulseMotionActive = pulseMotionActive,
                pulseScaleState = pulseScaleState,
                pulseAlphaState = pulseAlphaState,
                onSelectAvatar = onSelectAvatar,
                onSelectObject = onSelectObject,
                modifier = Modifier.size(scopeSize),
                showRingLegend = false,
                showNearestReadout = false,
                compact = compactScope,
            )
        }

        if (portraitLayout) {
            val portraitGap = minOf(listSpacing, 2.dp)
            val horizontalGap = minOf(look.densityTokens.sectionSpacing, 8.dp)
            val isScaledText = currentEffectiveFontScale() > 1.15f
            Column(
                modifier = mod.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 1.dp),
                verticalArrangement = Arrangement.spacedBy(portraitGap),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(horizontalGap),
                    verticalAlignment = Alignment.Top,
                ) {
                    scopeFrame(portraitScopeSize, true)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(portraitGap),
                        horizontalAlignment = Alignment.Start,
                    ) {
                        if (isObjectMode) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(portraitGap),
                                verticalAlignment = Alignment.Top,
                            ) {
                                ThemedViewportOverlay(
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("radar_ring_legend"),
                                    shape = LocalLinkpointLook.current.tileShape,
                                    tonalElevation = 0.dp,
                                    shadowElevation = 0.dp,
                                    allowTacticalFrame = false,
                                ) {
                                    FlowRow(
                                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(minOf(listSpacing, 4.dp)),
                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
                                    ) {
                                        RadarRingLegendRow(
                                            label = stringResource(R.string.radar_ring_whisper_label),
                                            color = legendWhisperColor,
                                        )
                                        RadarRingLegendRow(
                                            label = stringResource(R.string.radar_ring_chat_label),
                                            color = legendChatColor,
                                        )
                                        RadarRingLegendRow(
                                            label = stringResource(R.string.radar_ring_shout_label),
                                            color = legendShoutColor,
                                        )
                                    }
                                }
                                if (collapseToggle != null) {
                                    collapseToggle()
                                }
                            }
                        } else {
                            ThemedViewportOverlay(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("radar_ring_legend"),
                                shape = LocalLinkpointLook.current.tileShape,
                                tonalElevation = 0.dp,
                                shadowElevation = 0.dp,
                                allowTacticalFrame = false,
                            ) {
                                FlowRow(
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(minOf(listSpacing, 4.dp)),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
                                ) {
                                    RadarRingLegendRow(
                                        label = stringResource(R.string.radar_ring_whisper_label),
                                        color = legendWhisperColor,
                                    )
                                    RadarRingLegendRow(
                                        label = stringResource(R.string.radar_ring_chat_label),
                                        color = legendChatColor,
                                    )
                                    RadarRingLegendRow(
                                        label = stringResource(R.string.radar_ring_shout_label),
                                        color = legendShoutColor,
                                    )
                                }
                            }
                        }
                        ThemedViewportOverlay(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("radar_nearest_readout"),
                            shape = LocalLinkpointLook.current.tileShape,
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp,
                            allowTacticalFrame = false,
                        ) {
                            val contentCs = MaterialTheme.colorScheme
                            Text(
                                text = nearestReadoutText,
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                            )
                        }
                        if (!isObjectMode && !chipBelowScope) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(portraitGap),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ThemedChip(
                                    selected = tapToTeleportMode,
                                    onClick = { onTapToTeleportModeChange(!tapToTeleportMode) },
                                    label = {
                                        Text(
                                            text = if (tapToTeleportMode) {
                                                stringResource(R.string.social_people_tap_radar_teleport)
                                            } else {
                                                stringResource(R.string.social_people_tap_radar_walk_to)
                                            },
                                            maxLines = if (isScaledText) 2 else 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("radar_toggle_tap_mode"),
                                )
                                if (collapseToggle != null) {
                                    collapseToggle()
                                }
                            }
                        }
                    }
                }
                if (!isObjectMode && chipBelowScope) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(portraitGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedChip(
                            selected = tapToTeleportMode,
                            onClick = { onTapToTeleportModeChange(!tapToTeleportMode) },
                            label = {
                                Text(
                                    text = if (tapToTeleportMode) {
                                        stringResource(R.string.social_people_tap_radar_teleport)
                                    } else {
                                        stringResource(R.string.social_people_tap_radar_walk_to)
                                    },
                                    maxLines = if (isScaledText) 2 else 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("radar_toggle_tap_mode"),
                        )
                        if (collapseToggle != null) {
                            collapseToggle()
                        }
                    }
                }
                RadarShapeLegend(
                    friendColor = okColor,
                    residentColor = primary,
                    blockedColor = cs.error,
                    selfColor = selfFill,
                    compact = true,
                )
            }
        } else {
            BoxWithConstraints(modifier = mod) {
                val fontScale = currentEffectiveFontScale()
                val hPad = 10.dp
                val vPad = 6.dp
                val innerW = (maxWidth - hPad * 2).coerceAtLeast(0.dp)
                val innerH = (maxHeight - vPad * 2).coerceAtLeast(0.dp)
                val useSidecarRow = maxWidth >= maxHeight * 1.1f ||
                    maxHeight < (220.dp * fontScale.coerceAtLeast(1f))
                val panelGap = if (useSidecarRow) minOf(listSpacing, 6.dp) else listSpacing
                val metadataGap = minOf(listSpacing, 4.dp)

                val metadataColumn: @Composable (Modifier) -> Unit = { metaMod ->
                    Column(
                        modifier = metaMod.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(metadataGap),
                        horizontalAlignment = Alignment.Start,
                    ) {
                        if (!isObjectMode) {
                            ThemedChip(
                                selected = tapToTeleportMode,
                                onClick = { onTapToTeleportModeChange(!tapToTeleportMode) },
                                label = {
                                    Text(
                                        text = if (tapToTeleportMode) {
                                            stringResource(R.string.social_people_tap_radar_teleport)
                                        } else {
                                            stringResource(R.string.social_people_tap_radar_walk_to)
                                        },
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                modifier = Modifier.testTag("radar_toggle_tap_mode"),
                            )
                        }
                        ThemedViewportOverlay(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("radar_nearest_readout"),
                            shape = LocalLinkpointLook.current.tileShape,
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp,
                            allowTacticalFrame = false,
                        ) {
                            val frostedCs = MaterialTheme.colorScheme
                            Text(
                                text = nearestReadoutText,
                                style = MaterialTheme.typography.labelSmall,
                                color = frostedCs.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
                            )
                        }
                        ThemedViewportOverlay(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("radar_ring_legend"),
                            shape = LocalLinkpointLook.current.tileShape,
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp,
                            allowTacticalFrame = false,
                        ) {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                                horizontalArrangement = Arrangement.spacedBy(listSpacing),
                                verticalArrangement = Arrangement.spacedBy(metadataGap),
                            ) {
                                RadarRingLegendRow(
                                    label = stringResource(R.string.radar_ring_whisper_label),
                                    color = legendWhisperColor,
                                )
                                RadarRingLegendRow(
                                    label = stringResource(R.string.radar_ring_chat_label),
                                    color = legendChatColor,
                                )
                                RadarRingLegendRow(
                                    label = stringResource(R.string.radar_ring_shout_label),
                                    color = legendShoutColor,
                                )
                            }
                        }
                        RadarShapeLegend(
                            friendColor = okColor,
                            residentColor = primary,
                            blockedColor = cs.error,
                            selfColor = selfFill,
                            compact = useSidecarRow,
                        )
                    }
                }

                if (useSidecarRow) {
                    val scopeSize = minOf(innerH, innerW * 0.42f).coerceAtLeast(0.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = hPad, vertical = vPad),
                        horizontalArrangement = Arrangement.spacedBy(panelGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        scopeFrame(scopeSize, true)
                        metadataColumn(Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    val scopeSize = minOf(innerW, innerH * 0.55f).coerceAtLeast(0.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = hPad, vertical = vPad),
                        verticalArrangement = Arrangement.spacedBy(panelGap),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        scopeFrame(scopeSize, false)
                        metadataColumn(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }
}

/**
 * Self-contained interactive polar Radar scope shared between [RadarScreen] and
 * [PersistentRadarMapPane] without mounting the avatar list or filter controls.
 */
@Composable
internal fun RadarScope(
    host: ViewerHost,
    selectedAvatarId: UUID?,
    onSelectAvatar: (UUID) -> Unit,
    modifier: Modifier = Modifier,
    tapToTeleportMode: Boolean = false,
    compact: Boolean = false,
) {
    val rawNearby by host.visibleNearby.collectAsStateWithLifecycle()
    val nearby = remember(rawNearby) { nearbyWithIdentity(rawNearby) }
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val contactSetState by host.contactSetState.collectAsStateWithLifecycle()
    val avatarMarkColors by host.avatarMarkColors.collectAsStateWithLifecycle()
    val agentPos by host.session.agentPosition.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val decorativeMotionAllowed = LocalDecorativeMotionAllowed.current

    val hideNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowNames()
    }
    val hideLocation = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
    val friendIdSet = remember(friends) { friends.mapTo(HashSet()) { it.id } }
    val selfPosArray = remember(agentPos) {
        agentPos?.let { floatArrayOf(it.x, it.y, it.z) }
    }
    val selfX = agentPos?.x ?: 128f
    val selfY = agentPos?.y ?: 128f
    val selfZ = agentPos?.z ?: 30f
    val selectedAvatar = remember(nearby, selectedAvatarId) {
        selectedAvatarId?.let { id -> nearby.firstOrNull { it.id == id } }
    }
    val radarSummary = remember(nearby, friendIdSet, mutedIds, agentPos) {
        RadarAccessibility.summarizeRadar(
            nearby = nearby,
            selfPosition = selfPosArray,
            friendIds = friendIdSet,
            mutedIds = mutedIds,
        )
    }.asString()
    val nearestAvatar = remember(nearby, agentPos) {
        RadarAccessibility.findNearestAvatar(nearby, selfPosArray)
    }
    val nearestDistMeters = nearestAvatar?.let { av ->
        av.distance?.takeIf { it.isFinite() && it >= 0.0 }?.toFloat()
            ?: hypot((av.x - selfX).toDouble(), (av.y - selfY).toDouble()).toFloat()
    }
    val nearestBandLabel = nearestDistMeters?.let { dist ->
        when (RadarAccessibility.classifyDistanceBand(dist)) {
            RadarDistanceBand.WHISPER -> stringResource(R.string.radar_band_whisper)
            RadarDistanceBand.CHAT -> stringResource(R.string.radar_band_chat)
            RadarDistanceBand.SHOUT -> stringResource(R.string.radar_band_shout)
            RadarDistanceBand.OUT_OF_RANGE -> stringResource(R.string.radar_band_far)
        }
    }
    val nearestMeters = nearestDistMeters?.let { RadarAccessibility.saturatingRoundedMeters(it) }
    val nearestReadoutText = if (nearestMeters != null && nearestBandLabel != null) {
        stringResource(R.string.radar_nearest_readout, nearestMeters, nearestBandLabel)
    } else {
        stringResource(R.string.radar_nearest_none)
    }
    val motion = rememberEffectiveLinkpointMotion()
    val pulseMotionActive = decorativeMotionAllowed && !motion.isMotionCollapsed
    val pulseScaleState: State<Float>?
    val pulseAlphaState: State<Float>?
    if (pulseMotionActive) {
        val infiniteTransition = rememberInfiniteTransition(label = "radar_scope_self_pulse")
        pulseScaleState = infiniteTransition.animateFloat(
            initialValue = 1f,
            targetValue = 2.6f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "radar_scope_self_pulse_scale",
        )
        pulseAlphaState = infiniteTransition.animateFloat(
            initialValue = 0.65f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "radar_scope_self_pulse_alpha",
        )
    } else {
        pulseScaleState = null
        pulseAlphaState = null
    }

    RadarScope(
        host = host,
        nearby = nearby,
        contactSetState = contactSetState,
        avatarMarkColors = avatarMarkColors,
        friendIdSet = friendIdSet,
        mutedIds = mutedIds,
        hideNames = hideNames,
        hideLocation = hideLocation,
        tapToTeleportMode = tapToTeleportMode,
        isObjectMode = false,
        nearbyObjects = emptyList(),
        selectedAvatar = selectedAvatar,
        selectedObjectLocalId = null,
        selfX = selfX,
        selfY = selfY,
        selfZ = selfZ,
        radarSummary = radarSummary,
        nearestAvatar = nearestAvatar,
        nearestObject = null,
        nearestReadoutText = nearestReadoutText,
        pulseMotionActive = pulseMotionActive,
        pulseScaleState = pulseScaleState,
        pulseAlphaState = pulseAlphaState,
        onSelectAvatar = onSelectAvatar,
        onSelectObject = {},
        modifier = modifier,
        compact = compact,
    )
}

@Composable
internal fun RadarScope(
    host: ViewerHost,
    nearby: List<NearbyAvatar>,
    contactSetState: ContactSetState,
    avatarMarkColors: Map<UUID, MiniMapMarkColor>,
    friendIdSet: Set<UUID>,
    mutedIds: Set<UUID>,
    hideNames: Boolean,
    hideLocation: Boolean,
    tapToTeleportMode: Boolean,
    isObjectMode: Boolean,
    nearbyObjects: List<AreaSearchItem>,
    selectedAvatar: NearbyAvatar?,
    selectedObjectLocalId: Long?,
    selfX: Float,
    selfY: Float,
    selfZ: Float,
    radarSummary: String,
    nearestAvatar: NearbyAvatar?,
    nearestObject: AreaSearchItem?,
    nearestReadoutText: String,
    pulseMotionActive: Boolean,
    pulseScaleState: State<Float>?,
    pulseAlphaState: State<Float>?,
    onSelectAvatar: (UUID) -> Unit,
    onSelectObject: (Long) -> Unit,
    modifier: Modifier = Modifier,
    showRingLegend: Boolean = true,
    showNearestReadout: Boolean = true,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val radarShape = look.cardShape
    val radarSurfaceColor = look.tileSurface
    val radarContrastSurface = if (radarSurfaceColor == Color.Transparent) {
        look.cardContrastSurface
    } else {
        radarSurfaceColor
    }
    val primary = cs.primary
    val tertiary = cs.tertiary
    val outline = cs.outlineVariant
    val okColor = lp.ok

    val highContrast = rememberHighContrastEnabled()
    val legendSurfaceColor = cs.surfaceContainer
    val legendColors = remember(primary, okColor, tertiary, legendSurfaceColor, highContrast) {
        resolveRadarRingLegendColors(
            primary = primary,
            okColor = okColor,
            tertiary = tertiary,
            legendSurfaceColor = legendSurfaceColor,
            highContrast = highContrast,
        )
    }
    val legendWhisperColor = legendColors.whisper
    val legendChatColor = legendColors.chat
    val legendShoutColor = legendColors.shout

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        modifier = modifier.testTag("radar_scope_frame"),
        shape = radarShape,
        containerColor = radarSurfaceColor,
        border = look.cardBorder,
        borderColor = outline,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Box(Modifier.fillMaxSize().padding(if (compact) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.compactSpacing)) {
            RadarPlotCanvas(
                host = host,
                radarSurfaceColor = radarContrastSurface,
                nearby = nearby,
                contactSetState = contactSetState,
                avatarMarkColors = avatarMarkColors,
                isObjectMode = isObjectMode,
                nearbyObjects = nearbyObjects,
                mutedIds = mutedIds,
                hideNames = hideNames,
                hideLocation = hideLocation,
                tapToTeleportMode = tapToTeleportMode,
                friendIdSet = friendIdSet,
                selectedAvatar = selectedAvatar,
                selectedObjectLocalId = selectedObjectLocalId,
                selfX = selfX,
                selfY = selfY,
                selfZ = selfZ,
                radarSummary = radarSummary,
                nearestAvatar = nearestAvatar,
                nearestObject = nearestObject,
                pulseMotionActive = pulseMotionActive,
                pulseScaleState = pulseScaleState,
                pulseAlphaState = pulseAlphaState,
                onSelectAvatar = onSelectAvatar,
                onSelectObject = onSelectObject,
            )
            if (showRingLegend) {
                // Top-right stacked micro ring legend
                ThemedViewportOverlay(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(LocalLinkpointDensity.current.microSpacing)
                        .testTag("radar_ring_legend"),
                    shape = LocalLinkpointLook.current.tileShape,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    allowTacticalFrame = false,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
                    ) {
                        RadarRingLegendRow(
                            label = stringResource(R.string.radar_ring_whisper_label),
                            color = legendWhisperColor,
                        )
                        RadarRingLegendRow(
                            label = stringResource(R.string.radar_ring_chat_label),
                            color = legendChatColor,
                        )
                        RadarRingLegendRow(
                            label = stringResource(R.string.radar_ring_shout_label),
                            color = legendShoutColor,
                        )
                    }
                }
            }

            if (showNearestReadout) {
                // Bottom-left quiet nearest-target readout
                ThemedViewportOverlay(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(if (compact) 2.dp else LocalLinkpointDensity.current.microSpacing)
                        .testTag("radar_nearest_readout"),
                    shape = LocalLinkpointLook.current.tileShape,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    allowTacticalFrame = false,
                ) {
                    Text(
                        text = nearestReadoutText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = if (compact) LocalLinkpointDensity.current.compactSpacing else LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            vertical = if (compact) 2.dp else LocalLinkpointDensity.current.microSpacing,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun RadarPlotCanvas(
    host: ViewerHost,
    radarSurfaceColor: Color,
    nearby: List<NearbyAvatar>,
    contactSetState: ContactSetState,
    avatarMarkColors: Map<UUID, MiniMapMarkColor>,
    isObjectMode: Boolean,
    nearbyObjects: List<AreaSearchItem>,
    mutedIds: Set<UUID>,
    hideNames: Boolean,
    hideLocation: Boolean,
    tapToTeleportMode: Boolean,
    friendIdSet: Set<UUID>,
    selectedAvatar: NearbyAvatar?,
    selectedObjectLocalId: Long?,
    selfX: Float,
    selfY: Float,
    selfZ: Float,
    radarSummary: String,
    nearestAvatar: NearbyAvatar?,
    nearestObject: AreaSearchItem?,
    pulseMotionActive: Boolean,
    pulseScaleState: State<Float>?,
    pulseAlphaState: State<Float>?,
    onSelectAvatar: (UUID) -> Unit,
    onSelectObject: (Long) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val navChrome = LocalLinkpointLayout.current.navChrome
    val crtEnabled = LocalCrtEffectsEnabled.current
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val primary = cs.primary
    val secondary = cs.secondary
    val tertiary = cs.tertiary
    val subtlePrimaryTint = cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.10f)
    val outline = cs.outlineVariant
    val reticleStroke = lp.trackOutline
    val okColor = lp.ok
    val specularHighlight = lp.specularHighlight
    val selfFill = cs.primary
    val selfHalo = cs.background
    fun bandColorFor(band: RadarDistanceBand): Color = radarBandColor(band, cs, lp)
    val textMeasurer = rememberTextMeasurer()
    val labelSmallTypography = MaterialTheme.typography.labelSmall
    val badgeTextStyle = remember(labelSmallTypography) {
        labelSmallTypography.copy(
            fontWeight = FontWeight.Bold,
        )
    }
    val shoutRingDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 6f)) }
    val friendHaloPath = remember { Path() }
    val friendDiamondPath = remember { Path() }

    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val colorVisionMode = LocalColorVisionMode.current
    val blockedMarkerColor = remember(cs.error, selfHalo, colorVisionMode, chromeFloor) {
        resolveBlockedRadarMarkerColor(
            blockedColor = cs.error,
            haloColor = selfHalo,
            colorVisionMode = colorVisionMode,
            chromeFloor = chromeFloor,
        )
    }
    val standardPeopleRadarColors = remember(navChrome, primary, okColor, tertiary, outline, radarSurfaceColor, highContrast) {
        val profile = LookResolver.radarChromeProfileFor(navChrome)
        if (profile.ringStyle == RadarRingStyle.STANDARD ||
            profile.crosshairStyle == RadarCrosshairStyle.STANDARD_OUTLINE ||
            profile.crosshairStyle == RadarCrosshairStyle.TOP_PIVOT_PRIMARY
        ) {
            resolveStandardPeopleRadarColors(
                primary = primary,
                okColor = okColor,
                tertiary = tertiary,
                outline = outline,
                radarSurfaceColor = radarSurfaceColor,
                highContrast = highContrast,
            )
        } else {
            null
        }
    }
    val cyberpunkRadarColors = remember(navChrome, primary, secondary, tertiary, okColor, radarSurfaceColor, highContrast, lp.reticleHalo) {
        if (navChrome == NavChrome.CYBERPUNK) {
            resolveCyberpunkRadarColors(
                primary = primary,
                secondary = secondary,
                tertiary = tertiary,
                okColor = okColor,
                radarSurfaceColor = radarSurfaceColor,
                highContrast = highContrast,
                reticleHalo = lp.reticleHalo,
            )
        } else {
            null
        }
    }
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val tacticalStrokes = remember(highContrast) { resolveTacticalStrokeTokens(highContrast) }
    val plotStrokes = remember(look, density, navChrome, tacticalStrokes, shoutRingDashEffect) {
        buildRadarPlotStrokes(look, density, navChrome, tacticalStrokes, shoutRingDashEffect)
    }
    val artDecoRadarColors = remember(
        navChrome,
        lp.metallic,
        primary,
        secondary,
        tertiary,
        okColor,
        radarSurfaceColor,
        reducedMotion,
        highContrast,
    ) {
        if (navChrome == NavChrome.LEFT_RAIL) {
            resolveArtDecoRadarColors(
                metallic = lp.metallic,
                primary = primary,
                secondary = secondary,
                tertiary = tertiary,
                okColor = okColor,
                radarSurfaceColor = radarSurfaceColor,
                reducedMotion = reducedMotion,
                highContrast = highContrast,
            )
        } else {
            null
        }
    }
    val orbitalDualRingColors = remember(navChrome, primary, secondary, lp.reticleHalo, radarSurfaceColor, highContrast) {
        if (navChrome == NavChrome.ORBITAL_HUD) {
            resolveOrbitalDualRingColors(
                primary = primary,
                secondary = secondary,
                reticleHalo = lp.reticleHalo,
                radarSurfaceColor = radarSurfaceColor,
                highContrast = highContrast,
            )
        } else {
            null
        }
    }
    val pipBoyRadarRingColors = remember(navChrome, primary, okColor, tertiary, radarSurfaceColor, highContrast) {
        if (LookResolver.radarChromeProfileFor(navChrome).ringStyle == RadarRingStyle.PIP_BOY) {
            resolvePipBoyRadarRingColors(
                primary = primary,
                okColor = okColor,
                tertiary = tertiary,
                radarSurfaceColor = radarSurfaceColor,
                highContrast = highContrast,
            )
        } else {
            null
        }
    }
    val stargatePeopleRadarColors = remember(
        navChrome,
        reticleStroke,
        primary,
        okColor,
        tertiary,
        radarSurfaceColor,
        highContrast,
    ) {
        val profile = LookResolver.radarChromeProfileFor(navChrome)
        if (
            profile.ringStyle == RadarRingStyle.STARGATE_TACTICAL ||
            profile.crosshairStyle == RadarCrosshairStyle.STARGATE_RETICLE
        ) {
            resolveStargatePeopleRadarColors(
                reticleStroke = reticleStroke,
                primary = primary,
                okColor = okColor,
                tertiary = tertiary,
                radarSurfaceColor = radarSurfaceColor,
                highContrast = highContrast,
            )
        } else {
            null
        }
    }
    val stargateTickColors = remember(navChrome, primary, secondary, lp.reticleHalo, highContrast) {
        if (LookResolver.radarChromeProfileFor(navChrome).perimeterStyle == RadarPerimeterStyle.STARGATE_CHEVRONS) {
            resolveStargateRadarTickColors(
                primary = primary,
                secondary = secondary,
                reticleHalo = lp.reticleHalo,
                highContrast = highContrast,
            )
        } else {
            null
        }
    }
    val elevationTagColors = remember(primary, cs.error, cs.onSurfaceVariant, radarSurfaceColor, highContrast) {
        resolveRadarElevationTagColors(
            primary = primary,
            error = cs.error,
            onSurfaceVariant = cs.onSurfaceVariant,
            radarSurfaceColor = radarSurfaceColor,
            highContrast = highContrast,
        )
    }
    val positiveElevColor = elevationTagColors.positive
    val negativeElevColor = elevationTagColors.negative
    val levelElevColor = elevationTagColors.level
    val positiveElevTextStyle = remember(badgeTextStyle, positiveElevColor) {
        badgeTextStyle.copy(color = positiveElevColor)
    }
    val negativeElevTextStyle = remember(badgeTextStyle, negativeElevColor) {
        badgeTextStyle.copy(color = negativeElevColor)
    }
    val levelElevTextStyle = remember(badgeTextStyle, levelElevColor) {
        badgeTextStyle.copy(color = levelElevColor)
    }
    val elevationTagCache = remember(
        textMeasurer,
        badgeTextStyle,
        positiveElevColor,
        negativeElevColor,
        levelElevColor,
    ) {
        RadarElevationTagCache<TextLayoutResult>()
    }
    val radarShape = LocalLinkpointLook.current.cardShape
    val pipBoyTokens = remember(cs, lp, highContrast) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
            highContrast = highContrast,
        )
    }

    val activateRegionCenter: () -> Unit = {
        val safeZ = host.session.agentPosition.value?.z ?: 30f
        if (tapToTeleportMode) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.teleportLocal(128f, 128f, safeZ)
            }
        } else {
            host.session.startAutoPilotTo(128f, 128f, safeZ)
        }
    }
    val performUiAudio = LocalUiAudioFeedback.current
    Canvas(
        Modifier
            .fillMaxSize()
            .testTag("radar_canvas")
            .linkpointFocusable(shape = radarShape)
            .onKeyEvent { event ->
                RadarAccessibility.handleRadarKeyEvent(
                    key = event.key,
                    type = event.type,
                    onActivate = {
                        if (isObjectMode) {
                            nearestObject?.let { obj ->
                                performUiAudio(UiInteractionSound.BUTTON_TAP)
                                onSelectObject(obj.localId)
                            }
                        } else if (nearestAvatar != null) {
                            performUiAudio(UiInteractionSound.BUTTON_TAP)
                            onSelectAvatar(nearestAvatar.id)
                        } else {
                            performUiAudio(UiInteractionSound.BUTTON_TAP)
                            activateRegionCenter()
                        }
                    },
                )
            }
            .let { mod ->
                val radarResources = LocalContext.current.resources
                val radarSemanticsLabels = RadarAccessibility.RadarCanvasSemanticsLabels(
                    nearestObjectFallback = stringResource(R.string.social_radar_nearest_object_fallback),
                    nearestResidentFallback = stringResource(R.string.social_radar_nearest_resident_fallback),
                    formatSelectTarget = { target ->
                        radarResources.getString(R.string.social_radar_action_select_target, target)
                    },
                    teleportToCenter = stringResource(R.string.social_radar_action_teleport_center),
                    walkToCenter = stringResource(R.string.social_radar_action_walk_center),
                    objectRadarMode = stringResource(R.string.social_radar_state_object_mode),
                    tapModeTeleport = stringResource(R.string.social_radar_state_tap_teleport),
                    tapModeWalkTo = stringResource(R.string.social_radar_state_tap_walk),
                )
                mod.semantics(
                    properties = RadarAccessibility.buildRadarCanvasSemantics(
                        summary = radarSummary,
                        nearestAvatar = nearestAvatar,
                        nearestObject = nearestObject,
                        isObjectMode = isObjectMode,
                        tapToTeleportMode = tapToTeleportMode,
                        hideNames = hideNames,
                        onSelectNearest = { avatar -> onSelectAvatar(avatar.id) },
                        onSelectNearestObject = { obj -> onSelectObject(obj.localId) },
                        onActivateCenter = if (isObjectMode) null else activateRegionCenter,
                        labels = radarSemanticsLabels,
                        performUiAudio = performUiAudio,
                    ),
                )
            }
            .pointerInput(isObjectMode, nearby, nearbyObjects, selfX, selfY, tapToTeleportMode) {
                detectTapGestures { offset ->
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val hitRadiusPx = 24.dp.toPx()
                    if (isObjectMode) {
                        val hitObj = RadarAccessibility.hitTestObjectOnCanvas(
                            tapX = offset.x,
                            tapY = offset.y,
                            selfX = selfX,
                            selfY = selfY,
                            canvasWidth = w,
                            canvasHeight = h,
                            nearbyObjects = nearbyObjects,
                            hitRadiusPx = hitRadiusPx,
                        )
                        if (hitObj != null) {
                            performUiAudio(UiInteractionSound.BUTTON_TAP)
                            onSelectObject(hitObj.localId)
                        }
                    } else {
                        val hit = RadarAccessibility.hitTestAvatarOnCanvas(
                            tapX = offset.x,
                            tapY = offset.y,
                            selfX = selfX,
                            selfY = selfY,
                            canvasWidth = w,
                            canvasHeight = h,
                            nearby = nearby,
                            hitRadiusPx = hitRadiusPx,
                        )
                        if (hit != null) {
                            performUiAudio(UiInteractionSound.BUTTON_TAP)
                            onSelectAvatar(hit.id)
                        } else {
                            performUiAudio(UiInteractionSound.BUTTON_TAP)
                            val (rx, ry) = RadarAccessibility.polarCanvasOffsetToRegionCoords(
                                tapX = offset.x,
                                tapY = offset.y,
                                selfX = selfX,
                                selfY = selfY,
                                canvasWidth = w,
                                canvasHeight = h,
                            )
                            val safeZ = host.session.agentPosition.value?.z ?: 30f
                            if (tapToTeleportMode) {
                                val _ = runConnectedSessionAction(host.session) {
                                    host.session.teleportLocal(rx, ry, safeZ)
                                }
                            } else {
                                host.session.startAutoPilotTo(rx, ry, safeZ)
                            }
                        }
                    }
                }
            },
    ) {
        val scopeCenter = Offset(size.width / 2f, size.height / 2f)
        val whisperRadius = RadarAccessibility.polarRingRadiusPx(
            RadarAccessibility.WHISPER_RANGE_METERS,
            size.width,
            size.height,
        )
        val chatRadius = RadarAccessibility.polarRingRadiusPx(
            RadarAccessibility.SAY_RANGE_METERS,
            size.width,
            size.height,
        )
        val shoutRadius = RadarAccessibility.polarRingRadiusPx(
            RadarAccessibility.SHOUT_RANGE_METERS,
            size.width,
            size.height,
        )

        // Subtle background grid
        val gridStep = 28.dp.toPx().coerceAtLeast(16f)
        val gridStrokePx = tacticalStrokes.radarGrid.toPx()
        val gridColor = outline.copy(alpha = 0.22f)
        var gx = gridStep
        while (gx < size.width) {
            drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = gridStrokePx)
            gx += gridStep
        }
        var gy = gridStep
        while (gy < size.height) {
            drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = gridStrokePx)
            gy += gridStep
        }

        val radarProfile = LookResolver.radarChromeProfileFor(navChrome)
        val crosshairStrokePx = tacticalStrokes.radarCrosshair.toPx()

        // Cardinal crosshair axes centered on self (Pip-Boy delegates crosshairs + 16 ticks to shared helper)
        drawRadarCrosshairAxes(
            scopeCenter = scopeCenter,
            radarProfile = radarProfile,
            crosshairStrokePx = crosshairStrokePx,
            cyberpunkRadarColors = cyberpunkRadarColors,
            stargatePeopleRadarColors = stargatePeopleRadarColors,
            artDecoRadarColors = artDecoRadarColors,
            standardPeopleRadarColors = standardPeopleRadarColors,
        )

        // Design-pack tactical perimeter accents aligned to polar shoutRadius
        drawRadarTacticalPerimeter(
            navChrome = navChrome,
            scopeCenter = scopeCenter,
            shoutRadius = shoutRadius,
            primary = primary,
            secondary = secondary,
            subtlePrimaryTint = subtlePrimaryTint,
            reticleStroke = reticleStroke,
            reticleHalo = lp.reticleHalo,
            specularHighlight = specularHighlight,
            radarSurfaceColor = radarSurfaceColor,
            cyberpunkRadarColors = cyberpunkRadarColors,
            pipBoyTokens = pipBoyTokens,
            artDecoRadarColors = artDecoRadarColors,
            stargateTickColors = stargateTickColors,
            orbitalDualRingColors = orbitalDualRingColors,
            highContrast = highContrast,
        )

        // Three concentric self-centered polar rings: SHOUT 100m, CHAT 20m, WHISPER 10m
        drawCircle(
            color = when (radarProfile.ringStyle) {
                RadarRingStyle.STARGATE_TACTICAL -> requireNotNull(stargatePeopleRadarColors).shoutRing
                RadarRingStyle.CYBERPUNK -> requireNotNull(cyberpunkRadarColors).shoutRing
                RadarRingStyle.ART_DECO -> requireNotNull(artDecoRadarColors).shoutRing
                RadarRingStyle.PIP_BOY -> requireNotNull(pipBoyRadarRingColors).shoutRing
                RadarRingStyle.STANDARD -> requireNotNull(standardPeopleRadarColors).shoutRing
            },
            radius = shoutRadius,
            center = scopeCenter,
            style = plotStrokes.shoutRing,
        )
        drawCircle(
            color = when (radarProfile.ringStyle) {
                RadarRingStyle.STARGATE_TACTICAL -> requireNotNull(stargatePeopleRadarColors).chatRing
                RadarRingStyle.CYBERPUNK -> requireNotNull(cyberpunkRadarColors).chatRing
                RadarRingStyle.ART_DECO -> requireNotNull(artDecoRadarColors).chatRing
                RadarRingStyle.PIP_BOY -> requireNotNull(pipBoyRadarRingColors).chatRing
                RadarRingStyle.STANDARD -> requireNotNull(standardPeopleRadarColors).chatRing
            },
            radius = chatRadius,
            center = scopeCenter,
            style = plotStrokes.chatRing,
        )
        drawCircle(
            color = when (radarProfile.ringStyle) {
                RadarRingStyle.STARGATE_TACTICAL -> requireNotNull(stargatePeopleRadarColors).whisperRing
                RadarRingStyle.CYBERPUNK -> requireNotNull(cyberpunkRadarColors).whisperRing
                RadarRingStyle.ART_DECO -> requireNotNull(artDecoRadarColors).whisperRing
                RadarRingStyle.PIP_BOY -> requireNotNull(pipBoyRadarRingColors).whisperRing
                RadarRingStyle.STANDARD -> requireNotNull(standardPeopleRadarColors).whisperRing
            },
            radius = whisperRadius,
            center = scopeCenter,
            style = plotStrokes.whisperRing,
        )

        // Directional heading cone anchored at scope center
        val coneRadius = (chatRadius * 1.15f).coerceAtLeast(24f)
        val yawDeg = -Math.toDegrees(host.session.bodyYawRadians.toDouble()).toFloat()
        val coneAlpha = radarHeadingConeAlpha(navChrome = navChrome, crtEnabled = crtEnabled)
        drawArc(
            color = primary.copy(alpha = coneAlpha),
            startAngle = yawDeg - 25f,
            sweepAngle = 50f,
            useCenter = true,
            topLeft = Offset(scopeCenter.x - coneRadius, scopeCenter.y - coneRadius),
            size = Size(coneRadius * 2f, coneRadius * 2f),
        )

        fun drawElevationTag(blipPos: Offset, zDelta: Int, isSelectedTarget: Boolean) {
            if (hideLocation) return
            if (zDelta == 0 && !isSelectedTarget) return
            val layoutResult = elevationTagCache.getOrPut(zDelta) {
                val labelText = RadarElevationLogic.formatElevationDelta(zDelta)
                val labelStyle = when {
                    zDelta > 0 -> positiveElevTextStyle
                    zDelta < 0 -> negativeElevTextStyle
                    else -> levelElevTextStyle
                }
                textMeasurer.measure(
                    text = labelText,
                    style = labelStyle,
                )
            }
            val tx = (blipPos.x - layoutResult.size.width / 2f)
                .coerceIn(2f, (size.width - layoutResult.size.width - 2f).coerceAtLeast(2f))
            val ty = (blipPos.y - 14f - layoutResult.size.height)
                .coerceIn(2f, (size.height - layoutResult.size.height - 2f).coerceAtLeast(2f))
            drawText(
                textLayoutResult = layoutResult,
                topLeft = Offset(tx, ty),
            )
        }

        if (isObjectMode) {
            for (obj in nearbyObjects) {
                val p = RadarAccessibility.polarCoordsToCanvasOffset(
                    targetX = obj.worldPos.x,
                    targetY = obj.worldPos.y,
                    selfX = selfX,
                    selfY = selfY,
                    canvasWidth = size.width,
                    canvasHeight = size.height,
                )
                val isSelectedObj = selectedObjectLocalId == obj.localId
                val band = RadarAccessibility.classifyDistanceBand(obj.distanceMeters)
                val blipColor = bandColorFor(band)
                val zDelta = RadarElevationLogic.computeElevationDeltaMeters(obj.worldPos.z, selfZ)
                if (isSelectedObj) {
                    drawCircle(
                        color = blipColor,
                        radius = 14f,
                        center = p,
                        style = plotStrokes.selectionRing,
                    )
                }
                // Square blip for objects
                val haloHalf = 7.5f
                val half = 5.5f
                drawRect(
                    color = selfHalo,
                    topLeft = Offset(p.x - haloHalf, p.y - haloHalf),
                    size = Size(haloHalf * 2f, haloHalf * 2f),
                )
                drawRect(
                    color = blipColor,
                    topLeft = Offset(p.x - half, p.y - half),
                    size = Size(half * 2f, half * 2f),
                )
                zDelta?.let { drawElevationTag(p, it, isSelectedObj) }
            }
        } else {
            for (a in nearby) {
                val p = RadarAccessibility.polarCoordsToCanvasOffset(
                    targetX = a.x.toFloat(),
                    targetY = a.y.toFloat(),
                    selfX = selfX,
                    selfY = selfY,
                    canvasWidth = size.width,
                    canvasHeight = size.height,
                )
                val isSelected = selectedAvatar?.id == a.id
                val distM = a.distance?.toFloat()
                    ?: hypot((a.x - selfX).toDouble(), (a.y - selfY).toDouble()).toFloat()
                val band = RadarAccessibility.classifyDistanceBand(distM)
                val bandColor = bandColorFor(band)
                val zDelta = RadarElevationLogic.computeElevationDeltaMeters(a.z.toFloat(), selfZ)
                val markerKind = RadarAccessibility.resolveMarkerKind(a.id, friendIdSet, mutedIds)
                if (isSelected) {
                    drawCircle(
                        color = if (markerKind == RadarMarkerKind.BLOCKED) blockedMarkerColor else bandColor,
                        radius = 14f,
                        center = p,
                        style = plotStrokes.selectionRing,
                    )
                }
                when (markerKind) {
                    RadarMarkerKind.FRIEND -> {
                        val customArgb = avatarMarkColors[a.id]?.argb
                            ?: ContactSets.resolve(contactSetState, a.id, isBlocked = false).colorArgb
                        val tintedColor = customArgb?.let {
                            contrastSafeContactColor(
                                colorArgb = it,
                                surface = radarSurfaceColor,
                                minRatio = chromeFloor,
                            )
                        }
                        friendHaloPath.reset()
                        friendHaloPath.moveTo(p.x, p.y - 10f)
                        friendHaloPath.lineTo(p.x + 10f, p.y)
                        friendHaloPath.lineTo(p.x, p.y + 10f)
                        friendHaloPath.lineTo(p.x - 10f, p.y)
                        friendHaloPath.close()

                        friendDiamondPath.reset()
                        friendDiamondPath.moveTo(p.x, p.y - 7.5f)
                        friendDiamondPath.lineTo(p.x + 7.5f, p.y)
                        friendDiamondPath.lineTo(p.x, p.y + 7.5f)
                        friendDiamondPath.lineTo(p.x - 7.5f, p.y)
                        friendDiamondPath.close()

                        drawPath(friendHaloPath, color = selfHalo)
                        drawPath(friendDiamondPath, color = tintedColor ?: bandColor)
                        drawPath(friendDiamondPath, color = selfHalo, style = plotStrokes.friendDiamond)
                    }

                    RadarMarkerKind.BLOCKED -> {
                        val haloHalf = 9f
                        val half = 7f
                        val blockedCrossStrokePx = plotStrokes.blockedMarkerWidthPx
                        drawRect(
                            color = selfHalo,
                            topLeft = Offset(p.x - haloHalf, p.y - haloHalf),
                            size = Size(haloHalf * 2f, haloHalf * 2f),
                        )
                        drawRect(
                            color = blockedMarkerColor,
                            topLeft = Offset(p.x - half, p.y - half),
                            size = Size(half * 2f, half * 2f),
                            style = plotStrokes.blockedMarker,
                        )
                        val cross = 4.5f
                        drawLine(
                            color = blockedMarkerColor,
                            start = Offset(p.x - cross, p.y - cross),
                            end = Offset(p.x + cross, p.y + cross),
                            strokeWidth = blockedCrossStrokePx,
                        )
                        drawLine(
                            color = blockedMarkerColor,
                            start = Offset(p.x + cross, p.y - cross),
                            end = Offset(p.x - cross, p.y + cross),
                            strokeWidth = blockedCrossStrokePx,
                        )
                    }

                    RadarMarkerKind.RESIDENT -> {
                        val customArgb = avatarMarkColors[a.id]?.argb
                            ?: ContactSets.resolve(contactSetState, a.id, isBlocked = false).colorArgb
                        val residentDotColor = customArgb?.let {
                            contrastSafeContactColor(
                                colorArgb = it,
                                surface = radarSurfaceColor,
                                minRatio = chromeFloor,
                            )
                        } ?: bandColor
                        drawCircle(selfHalo, 9f, p)
                        drawCircle(residentDotColor, 6.5f, p)
                    }
                }
                zDelta?.let { drawElevationTag(p, it, isSelected) }
            }
        }

        // Centered pulsing self marker (static when LocalDecorativeMotionAllowed is false)
        if (pulseMotionActive) {
            val pulseAlpha = pulseAlphaState?.value ?: 0f
            if (pulseAlpha > 0.01f) {
                val pulseScale = pulseScaleState?.value ?: 1f
                drawCircle(
                    color = selfFill.copy(alpha = pulseAlpha),
                    radius = 7f * pulseScale,
                    center = scopeCenter,
                )
            }
        }
        drawCircle(selfHalo, 9.5f, scopeCenter)
        drawCircle(selfFill, 6.5f, scopeCenter)
    }
}

private fun DrawScope.drawRadarCrosshairAxes(
    scopeCenter: Offset,
    radarProfile: RadarChromeProfile,
    crosshairStrokePx: Float,
    cyberpunkRadarColors: CyberpunkRadarColors?,
    stargatePeopleRadarColors: StargatePeopleRadarColors?,
    artDecoRadarColors: ArtDecoRadarColors?,
    standardPeopleRadarColors: StandardPeopleRadarColors?,
) {
    if (radarProfile.crosshairStyle == RadarCrosshairStyle.CYBERPUNK) {
        val colors = requireNotNull(cyberpunkRadarColors)
        val halo = colors.halo
        if (halo != null) {
            val haloPadPx = 2.dp.toPx()
            drawCyberpunkDualHaloLine(
                start = Offset(scopeCenter.x, 0f),
                end = Offset(scopeCenter.x, size.height),
                strokeColor = colors.crosshair,
                haloColor = halo,
                strokeWidthPx = crosshairStrokePx,
                haloPadPx = haloPadPx,
            )
            drawCyberpunkDualHaloLine(
                start = Offset(0f, scopeCenter.y),
                end = Offset(size.width, scopeCenter.y),
                strokeColor = colors.crosshair,
                haloColor = halo,
                strokeWidthPx = crosshairStrokePx,
                haloPadPx = haloPadPx,
            )
        } else {
            drawLine(
                color = colors.crosshair,
                start = Offset(scopeCenter.x, 0f),
                end = Offset(scopeCenter.x, size.height),
                strokeWidth = crosshairStrokePx,
            )
            drawLine(
                color = colors.crosshair,
                start = Offset(0f, scopeCenter.y),
                end = Offset(size.width, scopeCenter.y),
                strokeWidth = crosshairStrokePx,
            )
        }
        return
    }
    val crosshairColor = when (radarProfile.crosshairStyle) {
        RadarCrosshairStyle.STARGATE_RETICLE -> requireNotNull(stargatePeopleRadarColors).crosshair
        RadarCrosshairStyle.CYBERPUNK -> null
        RadarCrosshairStyle.TOP_PIVOT_PRIMARY -> requireNotNull(standardPeopleRadarColors).topPivotCrosshair
        RadarCrosshairStyle.ART_DECO -> requireNotNull(artDecoRadarColors).crosshair
        RadarCrosshairStyle.PIP_BOY_DELEGATED -> null
        RadarCrosshairStyle.STANDARD_OUTLINE -> requireNotNull(standardPeopleRadarColors).standardOutlineCrosshair
    }
    if (crosshairColor != null) {
        drawLine(
            color = crosshairColor,
            start = Offset(scopeCenter.x, 0f),
            end = Offset(scopeCenter.x, size.height),
            strokeWidth = crosshairStrokePx,
        )
        drawLine(
            color = crosshairColor,
            start = Offset(0f, scopeCenter.y),
            end = Offset(size.width, scopeCenter.y),
            strokeWidth = crosshairStrokePx,
        )
    }
}

@Immutable
internal data class RadarRingLegendColors(
    val whisper: Color,
    val chat: Color,
    val shout: Color,
)

internal fun resolveRadarRingLegendColors(
    primary: Color,
    okColor: Color,
    tertiary: Color,
    legendSurfaceColor: Color,
    highContrast: Boolean,
): RadarRingLegendColors {
    val textFloor = ColorContrast.textFloor(highContrast)
    return RadarRingLegendColors(
        whisper = ColorContrast.ensureMinContrast(primary, legendSurfaceColor, textFloor),
        chat = ColorContrast.ensureMinContrast(okColor, legendSurfaceColor, textFloor),
        shout = ColorContrast.ensureMinContrast(tertiary, legendSurfaceColor, textFloor),
    )
}

@Immutable
internal data class RadarElevationTagColors(
    val positive: Color,
    val negative: Color,
    val level: Color,
)

internal fun resolveRadarElevationTagColors(
    primary: Color,
    error: Color,
    onSurfaceVariant: Color,
    radarSurfaceColor: Color,
    highContrast: Boolean,
): RadarElevationTagColors {
    val textFloor = ColorContrast.textFloor(highContrast)
    return RadarElevationTagColors(
        positive = ColorContrast.ensureMinContrast(primary, radarSurfaceColor, textFloor),
        negative = ColorContrast.ensureMinContrast(error, radarSurfaceColor, textFloor),
        level = ColorContrast.ensureMinContrast(onSurfaceVariant, radarSurfaceColor, textFloor),
    )
}

private data class RadarPlotStrokes(
    val shoutRing: Stroke,
    val chatRing: Stroke,
    val whisperRing: Stroke,
    val selectionRing: Stroke,
    val friendDiamond: Stroke,
    val blockedMarker: Stroke,
    val blockedMarkerWidthPx: Float,
)

private fun buildRadarPlotStrokes(
    look: ResolvedLook,
    density: androidx.compose.ui.unit.Density,
    navChrome: NavChrome,
    tacticalStrokes: TacticalStrokeTokens,
    shoutRingDashEffect: PathEffect?,
): RadarPlotStrokes {
    val shoutWidth = resolveThemedCanvasStrokeWidth(
        look = look,
        baseWidth = if (navChrome == NavChrome.M3_EXPRESSIVE) 2.dp else tacticalStrokes.radarShoutRing,
    )
    val chatWidth = resolveThemedCanvasStrokeWidth(
        look = look,
        baseWidth = if (navChrome == NavChrome.M3_EXPRESSIVE) 2.dp else tacticalStrokes.radarChatRing,
    )
    val whisperWidth = resolveThemedCanvasStrokeWidth(
        look = look,
        baseWidth = if (navChrome == NavChrome.M3_EXPRESSIVE) 2.2.dp else tacticalStrokes.radarWhisperRing,
    )
    val selectionWidth = resolveThemedCanvasStrokeWidth(look, 2.5.dp)
    val friendWidth = resolveThemedCanvasStrokeWidth(look, 1.25.dp)
    val blockedWidth = resolveThemedCanvasStrokeWidth(look, 2.dp)
    return with(density) {
        val blockedPx = blockedWidth.toPx()
        RadarPlotStrokes(
            shoutRing = Stroke(width = shoutWidth.toPx(), pathEffect = shoutRingDashEffect),
            chatRing = Stroke(width = chatWidth.toPx()),
            whisperRing = Stroke(width = whisperWidth.toPx()),
            selectionRing = Stroke(width = selectionWidth.toPx()),
            friendDiamond = Stroke(width = friendWidth.toPx()),
            blockedMarker = Stroke(width = blockedPx),
            blockedMarkerWidthPx = blockedPx,
        )
    }
}
