package app.linkpoint.viewer.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ResolvedVirtualTourScene
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.data.SnapshotJournalStore
import app.linkpoint.viewer.data.VirtualTour
import app.linkpoint.viewer.data.VirtualTourHotspot
import app.linkpoint.viewer.data.VirtualTourHotspotType
import app.linkpoint.viewer.data.VirtualTourHtmlExporter
import app.linkpoint.viewer.data.VirtualTourScene
import app.linkpoint.viewer.data.VirtualTourStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedBorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Full-screen 360° Virtual Tour Composer and offline Walkthrough modal matching the approved
 * Stitch design (`2c829dd8e83844b7a87d1bc43f65c55e`).
 */
@Composable
internal fun VirtualTourComposerModal(
    host: ViewerHost,
    accountScope: String,
    initialTour: VirtualTour,
    available360Entries: List<SnapshotJournalEntry>,
    onConnectAndTeleport: (OfflineLandmarkItem) -> Unit,
    launchShareIntent: ((Intent) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = LocalLinkpointDensity.current
    val density = LocalDensity.current

    var tour by remember(initialTour.id) { mutableStateOf(initialTour) }
    var activeSceneIndex by remember(initialTour.id) { mutableIntStateOf(0) }
    var previewWalkMode by remember(initialTour.id) { mutableStateOf(false) }
    var placingHotspotMode by remember(initialTour.id) { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var toastMessage by remember { mutableStateOf<String?>(null) }

    var showRenameDialog by remember { mutableStateOf(false) }
    var showAddSceneDialog by remember { mutableStateOf(false) }
    var editingHotspot by remember { mutableStateOf<VirtualTourHotspot?>(null) }
    var pendingNewHotspotAngle by remember { mutableStateOf<SphericalAngle?>(null) }

    val resolvedScenes by produceState<List<ResolvedVirtualTourScene>>(
        initialValue = emptyList(),
        key1 = tour,
        key2 = available360Entries,
    ) {
        value = withContext(Dispatchers.IO) {
            VirtualTourStore.resolveScenes(
                tour = tour,
                journalEntries = available360Entries,
                isUriResolvable = { uri -> SnapshotJournalStore.isContentUriResolvable(context, uri) },
            )
        }
    }

    val safeIndex = activeSceneIndex.coerceIn(0, (resolvedScenes.size - 1).coerceAtLeast(0))
    val activeResolved = resolvedScenes.getOrNull(safeIndex)
    val activeScene = activeResolved?.scene

    val loadedPanorama by produceState<LoadedSphericalPanorama?>(
        initialValue = null,
        key1 = activeResolved?.journalEntry?.contentUri,
        key2 = activeResolved?.isMissing,
    ) {
        val uri = activeResolved?.takeUnless { it.isMissing }?.journalEntry?.contentUri
        value = if (uri.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                SphericalBitmapLoader.loadFromContentUri(context, uri)
            }
        }
    }
    DisposableEffect(loadedPanorama) {
        val current = loadedPanorama?.bitmap
        onDispose {
            if (current != null && !current.isRecycled) {
                current.recycle()
            }
        }
    }

    val initialYawForScene = remember(activeScene?.id, loadedPanorama?.poseHeadingDegrees) {
        val sceneYaw = activeScene?.initialYawDeg ?: 0f
        if (sceneYaw != 0f) sceneYaw else (loadedPanorama?.poseHeadingDegrees ?: 0f)
    }
    var yawDeg by remember(activeScene?.id, initialYawForScene) {
        mutableFloatStateOf(SphericalMath.normalizeYawDegrees(initialYawForScene))
    }
    var pitchDeg by remember(activeScene?.id) {
        mutableFloatStateOf(SphericalMath.clampPitchDegrees(activeScene?.initialPitchDeg ?: 0f))
    }
    var fovDeg by remember { mutableFloatStateOf(SphericalMath.DEFAULT_FOV_DEG) }
    var gyroAvailable by remember { mutableStateOf(false) }
    var gyroEnabled by remember { mutableStateOf(false) }
    var recenterSignal by remember { mutableIntStateOf(0) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    fun persistTour(updated: VirtualTour) {
        val stamped = updated.copy(updatedAtEpochMs = System.currentTimeMillis()).sanitized()
        tour = stamped
        scope.launch(Dispatchers.IO) {
            val _ = host.virtualTourStore.upsertTour(accountScope, stamped)
        }
    }

    fun updateActiveScene(transform: (VirtualTourScene) -> VirtualTourScene) {
        val current = activeScene ?: return
        val nextScenes = tour.scenes.map { if (it.id == current.id) transform(it) else it }
        persistTour(tour.copy(scenes = nextScenes))
    }

    val activeLandmark = remember(activeResolved?.journalEntry) {
        activeResolved?.journalEntry?.let { OfflineCompanionHubLogic.journalEntryToOfflineLandmarkItem(it) }
    }
    val sceneSubtitle = if (activeResolved != null) {
        val detail = activeResolved.coordinatesLabel ?: activeResolved.displayTitle
        stringResource(
            FeatureWorldToolsR.string.virtual_tour_scene_subtitle,
            safeIndex + 1,
            resolvedScenes.size.coerceAtLeast(1),
            detail,
        )
    } else {
        ""
    }
    val shareChooserTitle = stringResource(FeatureWorldToolsR.string.virtual_tour_share_chooser_title)
    val exportFailedMsg = stringResource(FeatureWorldToolsR.string.virtual_tour_export_failed)

    AccessibleModalOverlayHost(
        paneTitle = stringResource(FeatureWorldToolsR.string.virtual_tour_composer_title),
        onDismiss = onDismiss,
        scrimColor = Color.Transparent,
        overlayTestTag = "virtual_tour_composer_modal",
    ) { _, dismissOverlay ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(cs.surfaceContainerLowest),
        ) {
            val activeBitmap = loadedPanorama?.bitmap?.takeUnless { it.isRecycled }
            if (activeResolved == null || activeResolved.isMissing || activeBitmap == null) {
                TourMissingScenePlaceholder(
                    canRemove = activeScene != null && tour.scenes.size > 1,
                    onRemoveMissing = {
                        if (activeScene != null) {
                            val nextScenes = tour.scenes.filterNot { it.id == activeScene.id }
                            activeSceneIndex = (safeIndex - 1).coerceAtLeast(0)
                            persistTour(tour.copy(scenes = nextScenes))
                        }
                    },
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                SphericalPanoramaViewport(
                    bitmap = activeBitmap,
                    yawDeg = yawDeg,
                    pitchDeg = pitchDeg,
                    fovDeg = fovDeg,
                    onCameraChange = { y, p, f ->
                        yawDeg = y
                        pitchDeg = p
                        fovDeg = f
                    },
                    onRecenter = {
                        yawDeg = SphericalMath.normalizeYawDegrees(initialYawForScene)
                        pitchDeg = SphericalMath.clampPitchDegrees(activeScene?.initialPitchDeg ?: 0f)
                        fovDeg = SphericalMath.DEFAULT_FOV_DEG
                        recenterSignal += 1
                    },
                    gyroEnabled = gyroEnabled,
                    onGyroAvailabilityChange = { available ->
                        gyroAvailable = available
                        if (!available) gyroEnabled = false
                    },
                    gyroRecenterSignal = recenterSignal,
                    onTapSphericalAngle = if (!previewWalkMode && placingHotspotMode) {
                        { angle ->
                            placingHotspotMode = false
                            pendingNewHotspotAngle = angle
                        }
                    } else {
                        null
                    },
                    onViewportSizeChange = { viewportSize = it },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("virtual_tour_composer_viewport"),
                )
            }

            // Top & bottom subtle vignettes for HUD legibility
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 96.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(cs.hudOverlaySurface(look, cs.surfaceContainerLowest), Color.Transparent),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 180.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, cs.hudOverlaySurface(look, cs.surfaceContainerLowest)),
                        ),
                    ),
            )

            // Interactive 3D projected hotspots on the sphere
            if (activeScene != null && viewportSize.width > 0 && viewportSize.height > 0 && activeBitmap != null) {
                val aspect = viewportSize.width.toFloat() / viewportSize.height.toFloat()
                val halfNodePx = with(density) { 44.dp.toPx() }
                for (hotspot in activeScene.hotspots) {
                    if (hotspot.type == VirtualTourHotspotType.SLURL && activeLandmark == null) continue
                    val projected = SphericalMath.projectSphericalToViewport(
                        targetYawDeg = hotspot.yawDeg,
                        targetPitchDeg = hotspot.pitchDeg,
                        cameraYawDeg = yawDeg,
                        cameraPitchDeg = pitchDeg,
                        fovDeg = fovDeg,
                        aspectRatio = aspect,
                    )
                    if (!projected.visible) continue
                    val px = (projected.normX * viewportSize.width.toFloat() - halfNodePx).roundToInt()
                    val py = (projected.normY * viewportSize.height.toFloat() - halfNodePx).roundToInt()
                    TourHotspotNode(
                        hotspot = hotspot,
                        editable = !previewWalkMode,
                        onClick = {
                            if (previewWalkMode) {
                                when (hotspot.type) {
                                    VirtualTourHotspotType.PORTAL -> {
                                        val targetIdx = resolvedScenes.indexOfFirst { it.scene.id == hotspot.targetSceneId }
                                        if (targetIdx >= 0) activeSceneIndex = targetIdx
                                    }

                                    VirtualTourHotspotType.INFO -> {
                                        toastMessage = hotspot.note.ifBlank { hotspot.label }
                                    }

                                    VirtualTourHotspotType.SLURL -> {
                                        activeLandmark?.let(onConnectAndTeleport)
                                    }
                                }
                            } else {
                                editingHotspot = hotspot
                            }
                        },
                        onDragDelta = { dx, dy ->
                            if (!previewWalkMode) {
                                val nextNormX = ((projected.normX * viewportSize.width + dx) / viewportSize.width)
                                    .coerceIn(0.05f, 0.95f)
                                val nextNormY = ((projected.normY * viewportSize.height + dy) / viewportSize.height)
                                    .coerceIn(0.1f, 0.85f)
                                val newAngle = SphericalMath.unprojectViewportToSpherical(
                                    normX = nextNormX,
                                    normY = nextNormY,
                                    cameraYawDeg = yawDeg,
                                    cameraPitchDeg = pitchDeg,
                                    fovDeg = fovDeg,
                                    aspectRatio = aspect,
                                )
                                updateActiveScene { sc ->
                                    sc.copy(
                                        hotspots = sc.hotspots.map { h ->
                                            if (h.id == hotspot.id) {
                                                h.copy(yawDeg = newAngle.yawDeg, pitchDeg = newAngle.pitchDeg)
                                            } else {
                                                h
                                            }
                                        },
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .offset { IntOffset(px, py) }
                            .testTag("virtual_tour_hotspot_${hotspot.id}"),
                    )
                }
            }

            // Top translucent app bar
            TourComposerTopBar(
                title = tour.title,
                sceneSubtitle = sceneSubtitle,
                canRename = !previewWalkMode,
                exporting = exporting,
                canExport = resolvedScenes.isNotEmpty(),
                onBack = dismissOverlay,
                onRenameClick = { showRenameDialog = true },
                onExportClick = {
                    if (exporting) return@TourComposerTopBar
                    exporting = true
                    toastMessage = null
                    scope.launch {
                        try {
                            val intent = withContext(Dispatchers.IO) {
                                exportVirtualTourToShareIntent(
                                    context = context,
                                    tour = tour,
                                    resolvedScenes = resolvedScenes,
                                    chooserTitle = shareChooserTitle,
                                )
                            }
                            if (intent != null) {
                                if (launchShareIntent != null) {
                                    launchShareIntent(intent)
                                } else {
                                    context.startActivity(intent)
                                }
                            } else {
                                toastMessage = exportFailedMsg
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            toastMessage = exportFailedMsg
                        } finally {
                            exporting = false
                        }
                    }
                },
                modifier = Modifier.align(Alignment.TopCenter),
            )

            // Compass heading pill
            if (activeBitmap != null) {
                SphericalCompassHeadingPill(
                    yawDeg = yawDeg,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = densityTokens.sectionSpacing * 4),
                )
            }

            // Placement hint or info toast banner
            val bannerText = when {
                placingHotspotMode -> stringResource(FeatureWorldToolsR.string.virtual_tour_tap_sphere_hint)
                !toastMessage.isNullOrBlank() -> toastMessage
                else -> null
            }
            if (bannerText != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(
                            top = densityTokens.sectionSpacing * 7,
                            start = densityTokens.screenPadding,
                            end = densityTokens.screenPadding,
                        )
                        .clip(look.badgeShape)
                        .background(cs.hudOverlaySurface(look))
                        .themedBorder(shape = look.badgeShape, color = cs.primary)
                        .padding(
                            horizontal = densityTokens.controlHorizontalPadding,
                            vertical = densityTokens.rowVerticalPadding,
                        )
                        .testTag("virtual_tour_banner"),
                ) {
                    Text(
                        text = bannerText,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Floating right-side Gyro & Center buttons above bottom tray
            if (activeBitmap != null) {
                SphericalFloatingQuickControls(
                    gyroAvailable = gyroAvailable,
                    gyroEnabled = gyroEnabled,
                    onToggleGyro = { gyroEnabled = !gyroEnabled },
                    onRecenter = {
                        yawDeg = SphericalMath.normalizeYawDegrees(initialYawForScene)
                        pitchDeg = SphericalMath.clampPitchDegrees(activeScene?.initialPitchDeg ?: 0f)
                        fovDeg = SphericalMath.DEFAULT_FOV_DEG
                        recenterSignal += 1
                    },
                    gyroLabel = stringResource(FeatureWorldToolsR.string.virtual_tour_gyro_label),
                    gyroOffLabel = stringResource(FeatureWorldToolsR.string.virtual_tour_gyro_off),
                    centerLabel = stringResource(FeatureWorldToolsR.string.virtual_tour_center_label),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = densityTokens.screenPadding,
                            bottom = densityTokens.sectionSpacing * 12,
                        ),
                )
            }

            // Bottom translucent composer tray
            TourComposerBottomTray(
                host = host,
                accountScope = accountScope,
                resolvedScenes = resolvedScenes,
                selectedIndex = safeIndex,
                previewWalkMode = previewWalkMode,
                hasActiveLandmark = activeLandmark != null,
                onToggleAddPortal = { placingHotspotMode = !placingHotspotMode },
                onTogglePreviewWalk = {
                    previewWalkMode = !previewWalkMode
                    placingHotspotMode = false
                    toastMessage = null
                },
                onTeleportClick = { activeLandmark?.let(onConnectAndTeleport) },
                onSelectScene = { idx ->
                    activeSceneIndex = idx
                    toastMessage = null
                },
                onAddSceneClick = { showAddSceneDialog = true },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    if (showRenameDialog) {
        TourRenameDialog(
            currentTitle = tour.title,
            onSave = { newTitle ->
                persistTour(tour.copy(title = newTitle))
                showRenameDialog = false
            },
            onDismiss = { showRenameDialog = false },
        )
    }

    if (showAddSceneDialog) {
        TourAddSceneDialog(
            tour = tour,
            available360Entries = available360Entries,
            onAddScene = { newScene ->
                val nextScenes = tour.scenes + newScene
                persistTour(tour.copy(scenes = nextScenes))
                activeSceneIndex = nextScenes.lastIndex
                showAddSceneDialog = false
            },
            onDismiss = { showAddSceneDialog = false },
        )
    }

    val dialogHotspot = editingHotspot ?: pendingNewHotspotAngle?.let { angle ->
        val defaultTarget = resolvedScenes.firstOrNull { it.scene.id != activeScene?.id }
        VirtualTourHotspot(
            id = UUID.randomUUID().toString(),
            type = VirtualTourHotspotType.PORTAL,
            yawDeg = angle.yawDeg,
            pitchDeg = angle.pitchDeg,
            label = defaultTarget?.displayTitle.orEmpty(),
            targetSceneId = defaultTarget?.scene?.id,
        )
    }
    if (dialogHotspot != null && activeScene != null) {
        val isExisting = editingHotspot != null
        TourHotspotEditorDialog(
            hotspot = dialogHotspot,
            isExisting = isExisting,
            canAddSlurlPin = activeLandmark != null,
            otherScenes = resolvedScenes.filter { it.scene.id != activeScene.id },
            onSave = { updated ->
                updateActiveScene { sc ->
                    val nextList = if (isExisting) {
                        sc.hotspots.map { if (it.id == updated.id) updated else it }
                    } else {
                        sc.hotspots + updated
                    }
                    sc.copy(hotspots = nextList)
                }
                editingHotspot = null
                pendingNewHotspotAngle = null
            },
            onDelete = if (isExisting) {
                {
                    updateActiveScene { sc ->
                        sc.copy(hotspots = sc.hotspots.filterNot { it.id == dialogHotspot.id })
                    }
                    editingHotspot = null
                }
            } else {
                null
            },
            onDismiss = {
                editingHotspot = null
                pendingNewHotspotAngle = null
            },
        )
    }
}

@Composable
private fun TourMissingScenePlaceholder(
    canRemove: Boolean,
    onRemoveMissing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    Column(
        modifier = modifier
            .padding(horizontal = density.sectionSpacing)
            .clip(look.cardShape)
            .background(cs.hudOverlaySurface(look))
            .themedBorder(shape = look.cardShape)
            .padding(density.screenPadding)
            .testTag("virtual_tour_missing_scene_placeholder"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = density.listArrangement,
    ) {
        Icon(
            imageVector = LinkpointIcons.Media.Camera,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(32.dp),
        )
        Text(
            text = stringResource(FeatureWorldToolsR.string.virtual_tour_missing_scene_title),
            style = MaterialTheme.typography.titleMedium,
            color = cs.onSurface,
        )
        Text(
            text = stringResource(FeatureWorldToolsR.string.virtual_tour_missing_scene_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        if (canRemove) {
            ThemedButton(
                onClick = onRemoveMissing,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.testTag("virtual_tour_remove_missing_scene"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.virtual_tour_remove_scene))
            }
        }
    }
}

@Composable
private fun TourComposerTopBar(
    title: String,
    sceneSubtitle: String,
    canRename: Boolean,
    exporting: Boolean,
    canExport: Boolean,
    onBack: () -> Unit,
    onRenameClick: () -> Unit,
    onExportClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(cs.hudOverlaySurface(look))
            .safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            .padding(horizontal = density.controlHorizontalPadding, vertical = density.rowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = density.listArrangement,
    ) {
        ThemedIconButton(
            onClick = onBack,
            modifier = Modifier
                .defaultMinSize(minWidth = density.minTouchTarget, minHeight = density.minTouchTarget)
                .testTag("virtual_tour_back"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.Back,
                contentDescription = stringResource(FeatureWorldToolsR.string.virtual_tour_back_cd),
                tint = cs.onSurface,
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .themedAudioClickable(enabled = canRename, onClick = onRenameClick)
                .testTag("virtual_tour_title_header"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (sceneSubtitle.isNotEmpty()) {
                Text(
                    text = sceneSubtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("virtual_tour_scene_subtitle"),
                )
            }
        }
        ThemedButton(
            onClick = onExportClick,
            enabled = !exporting && canExport,
            variant = ThemedButtonVariant.PRIMARY,
            contentPadding = density.buttonContentPadding,
            modifier = Modifier
                .defaultMinSize(minHeight = 36.dp)
                .testTag("virtual_tour_export_button"),
        ) {
            Text(
                text = if (exporting) {
                    stringResource(FeatureWorldToolsR.string.virtual_tour_exporting)
                } else {
                    stringResource(FeatureWorldToolsR.string.virtual_tour_export_button)
                },
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TourComposerBottomTray(
    host: ViewerHost,
    accountScope: String,
    resolvedScenes: List<ResolvedVirtualTourScene>,
    selectedIndex: Int,
    previewWalkMode: Boolean,
    hasActiveLandmark: Boolean,
    onToggleAddPortal: () -> Unit,
    onTogglePreviewWalk: () -> Unit,
    onTeleportClick: () -> Unit,
    onSelectScene: (Int) -> Unit,
    onAddSceneClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(look.cardShape)
            .background(cs.hudOverlaySurface(look))
            .themedBorder(shape = look.cardShape)
            .padding(horizontal = density.screenPadding, vertical = density.cardPadding),
        verticalArrangement = density.listArrangement,
    ) {
        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = density.listArrangement,
        ) {
            if (!previewWalkMode) {
                ThemedButton(
                    onClick = onToggleAddPortal,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = density.minTouchTarget)
                        .testTag("virtual_tour_add_portal_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(density.compactSpacing))
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.virtual_tour_add_portal),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedButton(
                onClick = onTogglePreviewWalk,
                variant = if (previewWalkMode) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = density.minTouchTarget)
                    .testTag("virtual_tour_preview_walk_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Avatar.Walk,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(density.compactSpacing))
                Text(
                    text = if (previewWalkMode) {
                        stringResource(FeatureWorldToolsR.string.virtual_tour_edit_mode)
                    } else {
                        stringResource(FeatureWorldToolsR.string.virtual_tour_preview_walk)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hasActiveLandmark) {
                ThemedIconButton(
                    onClick = onTeleportClick,
                    modifier = Modifier
                        .size(density.minTouchTarget)
                        .clip(look.tileShape)
                        .background(cs.hudOverlaySurface(look, cs.surfaceContainerHigh))
                        .themedBorder(shape = look.tileShape)
                        .testTag("virtual_tour_teleport_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.TeleportTakeoff,
                        contentDescription = stringResource(FeatureWorldToolsR.string.virtual_tour_teleport_cd),
                        tint = cs.primary,
                    )
                }
            }
        }

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("virtual_tour_scene_filmstrip"),
            horizontalArrangement = density.listArrangement,
        ) {
            itemsIndexed(resolvedScenes, key = { _, item -> item.scene.id }) { idx, resolved ->
                TourFilmstripSceneCard(
                    host = host,
                    accountScope = accountScope,
                    resolved = resolved,
                    selected = idx == selectedIndex,
                    onClick = { onSelectScene(idx) },
                )
            }
            if (!previewWalkMode) {
                item(key = "add_scene_card") {
                    Column(
                        modifier = Modifier
                            .widthIn(min = 112.dp, max = 124.dp)
                            .aspectRatio(16f / 9f)
                            .clip(look.tileShape)
                            .background(cs.hudOverlaySurface(look, cs.surfaceContainerLow))
                            .themedBorder(shape = look.tileShape)
                            .themedAudioClickable(shape = look.tileShape, onClick = onAddSceneClick)
                            .testTag("virtual_tour_add_scene_card"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.AddCircleOutline,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.virtual_tour_add_scene),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TourRenameDialog(
    currentTitle: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draftTitle by remember(currentTitle) { mutableStateOf(currentTitle) }
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.virtual_tour_rename_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = { onSave(draftTitle) },
                variant = ThemedButtonVariant.PRIMARY,
            ) {
                Text(stringResource(FeatureWorldToolsR.string.virtual_tour_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(FeatureWorldToolsR.string.virtual_tour_cancel))
            }
        },
    ) {
        ThemedTextField(
            value = draftTitle,
            onValueChange = { draftTitle = it.take(VirtualTour.MAX_TITLE_LENGTH) },
            label = { Text(stringResource(FeatureWorldToolsR.string.virtual_tour_tour_name_field)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun TourAddSceneDialog(
    tour: VirtualTour,
    available360Entries: List<SnapshotJournalEntry>,
    onAddScene: (VirtualTourScene) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val existingEntryIds = remember(tour.scenes) { tour.scenes.mapTo(HashSet()) { it.journalEntryId } }
    val candidates = remember(available360Entries, existingEntryIds) {
        available360Entries.filter { it.id.toString() !in existingEntryIds }
    }
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.virtual_tour_pick_scene_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(FeatureWorldToolsR.string.virtual_tour_cancel))
            }
        },
    ) {
        Column(verticalArrangement = density.listArrangement) {
            if (candidates.isEmpty()) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.virtual_tour_no_more_360_scenes),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            } else {
                for (entry in candidates) {
                    val label = entry.parcelName?.takeIf { it.isNotBlank() }
                        ?: entry.regionName?.takeIf { it.isNotBlank() }
                        ?: entry.fileName
                    ThemedButton(
                        onClick = {
                            onAddScene(
                                VirtualTourScene(
                                    id = UUID.randomUUID().toString(),
                                    journalEntryId = entry.id.toString(),
                                    title = label,
                                ),
                            )
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("virtual_tour_pick_scene_${entry.id}"),
                    ) {
                        Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun TourHotspotNode(
    hotspot: VirtualTourHotspot,
    editable: Boolean,
    onClick: () -> Unit,
    onDragDelta: (dx: Float, dy: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val icon = when (hotspot.type) {
        VirtualTourHotspotType.PORTAL -> LinkpointIcons.Nav.ChevronRight
        VirtualTourHotspotType.INFO -> LinkpointIcons.Status.Info
        VirtualTourHotspotType.SLURL -> LinkpointIcons.World.TeleportTakeoff
    }
    Column(
        modifier = modifier
            .then(
                if (editable) {
                    Modifier.pointerInput(hotspot.id) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            onDragDelta(dragAmount.x, dragAmount.y)
                        }
                    }
                } else {
                    Modifier
                },
            )
            .themedAudioClickable(shape = look.badgeShape, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = density.microArrangement,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(look.badgeShape)
                .background(cs.hudOverlaySurface(look))
                .themedBorder(shape = look.badgeShape, color = cs.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = hotspot.label.ifBlank { hotspot.type.name },
                tint = cs.primary,
                modifier = Modifier.size(22.dp),
            )
        }
        if (hotspot.label.isNotBlank()) {
            Box(
                modifier = Modifier
                    .clip(look.badgeShape)
                    .background(cs.hudOverlaySurface(look))
                    .themedBorder(shape = look.badgeShape)
                    .padding(horizontal = density.controlHorizontalPadding, vertical = density.microSpacing),
            ) {
                Text(
                    text = hotspot.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TourFilmstripSceneCard(
    host: ViewerHost,
    accountScope: String,
    resolved: ResolvedVirtualTourScene,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val entry = resolved.journalEntry
    val thumb by produceState<Bitmap?>(
        initialValue = null,
        key1 = accountScope,
        key2 = entry?.id,
        key3 = entry?.hasThumbnail,
    ) {
        value = if (entry != null && entry.hasThumbnail) {
            withContext(Dispatchers.IO) {
                host.snapshotJournalStore.loadThumbnailBitmap(accountScope, entry.id)
            }
        } else {
            null
        }
    }
    DisposableEffect(thumb) {
        val current = thumb
        onDispose {
            if (current != null && !current.isRecycled) {
                current.recycle()
            }
        }
    }
    val imageBitmap = remember(thumb) { thumb?.takeIf { !it.isRecycled }?.asImageBitmap() }

    Box(
        modifier = Modifier
            .widthIn(min = 124.dp, max = 136.dp)
            .aspectRatio(16f / 9f)
            .clip(look.tileShape)
            .background(cs.surfaceContainerHigh)
            .themedBorder(
                shape = look.tileShape,
                color = if (selected) cs.primary else cs.outlineVariant,
            )
            .themedAudioClickable(shape = look.tileShape, onClick = onClick)
            .testTag("virtual_tour_filmstrip_card_${resolved.scene.id}"),
    ) {
        if (imageBitmap != null && !resolved.isMissing) {
            Image(
                bitmap = imageBitmap,
                contentDescription = resolved.displayTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = LinkpointIcons.Media.Camera,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier
                    .size(22.dp)
                    .align(Alignment.Center),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, cs.hudOverlaySurface(look, cs.surfaceContainerLowest)),
                    ),
                ),
        )
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(density.microSpacing)
                    .clip(look.badgeShape)
                    .background(cs.primaryContainer)
                    .padding(horizontal = density.hudChipHorizontalPadding, vertical = 2.dp),
            ) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("offline_hub_journal_360_badge")),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onPrimaryContainer,
                )
            }
        }
        Text(
            text = resolved.displayTitle,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = density.listSpacing, vertical = density.microSpacing),
        )
    }
}

@Composable
private fun TourHotspotEditorDialog(
    hotspot: VirtualTourHotspot,
    isExisting: Boolean,
    canAddSlurlPin: Boolean,
    otherScenes: List<ResolvedVirtualTourScene>,
    onSave: (VirtualTourHotspot) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    var type by remember(hotspot.id) { mutableStateOf(hotspot.type) }
    var label by remember(hotspot.id) { mutableStateOf(hotspot.label) }
    var note by remember(hotspot.id) { mutableStateOf(hotspot.note) }
    var targetSceneId by remember(hotspot.id) { mutableStateOf(hotspot.targetSceneId) }

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.virtual_tour_hotspot_dialog_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = {
                    onSave(
                        hotspot.copy(
                            type = type,
                            label = label,
                            note = note,
                            targetSceneId = if (type == VirtualTourHotspotType.PORTAL) targetSceneId else null,
                        ).sanitized(),
                    )
                },
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier.testTag("virtual_tour_hotspot_save"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.virtual_tour_save))
            }
        },
        dismissButton = {
            ThemedFlowActionRow(horizontalArrangement = density.listArrangement) {
                if (isExisting && onDelete != null) {
                    ThemedButton(
                        onClick = onDelete,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.testTag("virtual_tour_hotspot_delete"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.virtual_tour_delete))
                    }
                }
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.virtual_tour_cancel))
                }
            }
        },
    ) {
        Column(verticalArrangement = density.listArrangement) {
            ThemedFlowActionRow(modifier = Modifier.fillMaxWidth()) {
                ThemedChip(
                    label = { Text(stringResource(FeatureWorldToolsR.string.virtual_tour_hotspot_type_portal)) },
                    selected = type == VirtualTourHotspotType.PORTAL,
                    onClick = { type = VirtualTourHotspotType.PORTAL },
                )
                ThemedChip(
                    label = { Text(stringResource(FeatureWorldToolsR.string.virtual_tour_hotspot_type_info)) },
                    selected = type == VirtualTourHotspotType.INFO,
                    onClick = { type = VirtualTourHotspotType.INFO },
                )
                if (canAddSlurlPin) {
                    ThemedChip(
                        label = { Text(stringResource(FeatureWorldToolsR.string.virtual_tour_hotspot_type_slurl)) },
                        selected = type == VirtualTourHotspotType.SLURL,
                        onClick = { type = VirtualTourHotspotType.SLURL },
                    )
                }
            }
            ThemedTextField(
                value = label,
                onValueChange = { label = it.take(VirtualTourHotspot.MAX_LABEL_LENGTH) },
                label = { Text(stringResource(FeatureWorldToolsR.string.virtual_tour_hotspot_label_field)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (type == VirtualTourHotspotType.PORTAL && otherScenes.isNotEmpty()) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.virtual_tour_hotspot_target_label),
                    style = MaterialTheme.typography.labelMedium,
                )
                ThemedFlowActionRow(modifier = Modifier.fillMaxWidth()) {
                    for (candidate in otherScenes) {
                        ThemedChip(
                            label = { Text(candidate.displayTitle) },
                            selected = targetSceneId == candidate.scene.id,
                            onClick = {
                                targetSceneId = candidate.scene.id
                                if (label.isBlank()) {
                                    label = candidate.displayTitle
                                }
                            },
                        )
                    }
                }
            }
            if (type == VirtualTourHotspotType.INFO) {
                ThemedTextField(
                    value = note,
                    onValueChange = { note = it.take(VirtualTourHotspot.MAX_NOTE_LENGTH) },
                    label = { Text(stringResource(FeatureWorldToolsR.string.virtual_tour_hotspot_note_field)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * Downscales each tour scene's 360° JPEG, builds a self-contained offline HTML5 bundle via
 * [VirtualTourHtmlExporter], writes it into `<cacheDir>/shared/`, and returns an Android
 * `ACTION_SEND` chooser intent backed by `FileProvider`.
 */
internal fun exportVirtualTourToShareIntent(
    context: Context,
    tour: VirtualTour,
    resolvedScenes: List<ResolvedVirtualTourScene>,
    chooserTitle: String,
): Intent? {
    val payloads = resolvedScenes.map { resolved ->
        val entry = resolved.journalEntry
        val jpegBytes = if (!resolved.isMissing && entry != null) {
            val loaded = SphericalBitmapLoader.loadFromContentUri(
                context = context,
                contentUri = entry.contentUri,
                maxWidthPx = SphericalBitmapLoader.EXPORT_MAX_WIDTH,
                maxHeightPx = SphericalBitmapLoader.EXPORT_MAX_HEIGHT,
            )
            if (loaded != null) {
                try {
                    val out = ByteArrayOutputStream()
                    val compressed = loaded.bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
                    if (compressed) out.toByteArray() else null
                } finally {
                    if (!loaded.bitmap.isRecycled) {
                        loaded.bitmap.recycle()
                    }
                }
            } else {
                null
            }
        } else {
            null
        }
        VirtualTourHtmlExporter.buildScenePayload(resolved = resolved, jpegBytes = jpegBytes)
    }
    val html = VirtualTourHtmlExporter.generateHtml(
        tourTitle = tour.title,
        scenes = payloads,
    )
    val sharedDir = File(context.cacheDir, "shared").apply {
        val _ = mkdirs()
    }
    val safeName = tour.title
        .replace(Regex("[^A-Za-z0-9._-]"), "_")
        .trim('_')
        .ifBlank { "virtual_tour" }
        .take(48)
    val outFile = File(sharedDir, "linkpoint_tour_$safeName.html")
    outFile.writeText(html, Charsets.UTF_8)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", outFile)
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/html"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, tour.title)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(sendIntent, chooserTitle)
}
